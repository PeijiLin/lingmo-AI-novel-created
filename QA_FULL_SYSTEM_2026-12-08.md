# 灵墨 AI 小说创作平台 · 全系统全流程测试报告

- 测试日期：2026-12-08
- 测试方式：内置浏览器（ego-browser，任务空间 10）为主——UI 操作 + 浏览器上下文内 fetch 做 API 边界/红队探针；辅以只读后端日志、MinIO S3 直连探测
- 测试性质：**只测试、不修复**。本报告末尾为修复清单，未改任何业务代码，未提交代码。
- 分组：A 组对抗性功能测试（完整性与准确性），B 组红队测试（越权/注入/绕过/滥用）

---

## 1. 环境与 MinIO 补充记录

| 组件 | 状态 |
|---|---|
| 后端 | `java -jar target/novel-creation-platform-v2-0.0.1-SNAPSHOT.jar --minio.endpoint=http://127.0.0.1:9001`（既有 jar 重启）。`application-dev.yml` 实际连接：本机 PostgreSQL `localhost:5432/novel_system`、Redis localhost、Kafka localhost:9092、Chat=`token.sensenova.cn`、Embedding=DashScope 兼容端点 |
| 前端 | Vite dev，`localhost:5173`，`/api` 代理到 8088 |
| MinIO（本轮补） | 容器 `lingmo-minio` 已启动并保持运行：宿主 `9001->9000`（API）、`9002->9001`（控制台），根账号与后端 `minio:` 配置一致，数据卷 `lingmo-minio-data`。健康端点 200，S3 建桶/写入/签名读取/匿名 403/错密钥拒绝/重启后数据持久均验证通过（脚本 `minio-probe.py`） |
| MinIO 镜像绕行说明 | Docker Hub 上 `minio/minio` 官方镜像一个 ~281KB 层连续 4 次拉取校验失败（`failed size validation`，多标签复现）；`dl.min.io` 已停服（410 Gone）。最终用 GitHub Release 官方二进制（`RELEASE.2024-12-18T13-15-44Z`，SHA256 与官方校验文件一致）本地构建镜像 `lingmo-minio:local`，内容等价 |
| 端口占用 | 本机 9000 被未知 Python 进程（PID 28968）占用，故映射 9001，未动该进程 |
| 测试账号 | `qa_a_1208`（id 12，A/所有者）、`qa_b_1208`（id 13，B/攻击者）、`qa_ui_reg_1208`（id 16，UI 注册）、另注册 `qa_uni_1208`（中文密码）、`qa_role_1208`（带 role 字段）做边界 |
| Chat 模型 | 可用。FAST 异步任务真实生成完成（task 43，1062 tokens，产物正常落盘） |
| Embedding 模型 | **密钥无效（DashScope 返回 401 `invalid_api_key`）**。`/knowledgeBase/capability` 正确报告 `embeddingConfigured:false, chatConfigured:true`，前端据此置灰入库。受影响面见 §2 阻塞项 |

### 基线（非本轮新增失败）

- 后端：`mvn test`（Maven 3.9.15，`~/.m2/wrapper` 发行版）——147 suites，**962 tests，0 failures，0 errors，3 skipped**。
- 前端：`vue-tsc --build` 通过；`vitest --run`——74 files，**406 tests 全过**（有 `onBeforeUnmount` 误用警告，为测试卫生问题，不影响结论）。

---

## 2. 阻塞项（环境配置问题，与产品缺陷分开记）

| # | 阻塞 | 影响范围 |
|---|---|---|
| ENV-1 | Embedding 密钥无效（401） | 知识库文件/文本入库的向量化、Wiki 三段检索相似度兜底、旧版 SSE 的 RAG advisor、Wiki Bootstrap 的设定分块。主流水线 FAST 走路由检索可降级完成。入库同步失败时还会留下 PARSING 孤儿行（产品缺陷 BUG-05） |
| ENV-2 | 本机 9000 端口被占 | MinIO 改用 9001 映射；后端此前以 `--minio.endpoint=http://localhost:9000` 启动时实际连到该 Python 进程，知识库链路必然失败——即"本地连不上"的直接原因，补容器并改端点后容器侧已通 |

---

## 3. 缺陷清单（按严重度）

严重度：P0 阻断核心流程 / P1 严重功能缺陷或可利用越权 / P2 边界与健壮性 / P3 体验与一致性。每条含最小复现证据编号（脚本轮次中的用例 id）。

### P1

**BUG-01 知识库文件上传在 UI 上必失败（参数绑定名不一致）**
前端 FormData 字段名 `file`（`lingmo-web/src/api/knowledge.ts:42`），后端 `CustomizeKnowledgeBaseController.uploadFile` 的 `MultipartFile` 参数无 `@RequestParam("file")` 标注、按参数名 `multipartFile` 绑定。二者对不上：用前端字段上传任意文件一律 `40000 请求参数错误`（KB-07~16、KB-31）；用 `multipartFile` 字段可正常进入服务层（KB-30）。在 embedding 配置正常的环境下，用户从知识库页上传文件**永远失败**，且错误文案为误导性的"请求参数错误"。

**BUG-02 质量治理接口缺少归属校验（成本可被他人读、豁免可被他人改）**
章节/角色/Wiki/流水线的归属校验齐全（见 §5 通过项），但 `CostLedgerController`、`RuleExemptionController`、`ReviewQueueController` 均无所有者校验：
- B（非作者）可读取 A 书的成本汇总并**完整导出 CSV**（RED-07/08，FIN-02/03，含模型名与 token 数）；
- B 可给 A 的书新增规则豁免（RED-09，落库确认 FIN-01）、可复审 A 的豁免（RED-10）；
- 对根本不存在的人审项调用裁定接口返回 `data:true` 的成功（GOV-05、RED-11），误导前端。

**BUG-03 知识库来源删除缺少归属校验**
`POST /knowledgeBase/source/remove` 不校验所有者：B 成功删除了 A 的素材来源并返回"素材已删除"（KB-45→KB-46 清单复查）。而同域的上传写入有校验（KB-35 被 403）知识库删除也有校验（KB-47 `无权删除该知识库`），属同域不一致的漏网。

**BUG-04 全局异常信息泄露（多处 50000 直接回传内部异常原文）**
统一信封 `code:50000` 时 `msg` 是异常原文，出现在：
- embedding 上游 401 原文 + `request_id`（KB-18、KB-30、KB-33、KB-34、WIKI-02/03、DOWN-01/02）；
- Tika 空文件异常类名与堆栈语义（KB-32 `org.apache.tika.exception.ZeroByteFileException...`）；
- PostgreSQL 约束完整错误（含表名、失败行全部列值）（CHAR-06/07 年龄越界）；
- Spring 参数转换异常类名与输入值（BOOK-16/48、PIPE-11、RED-15）。
修复方向：全局异常处理对未知异常统一回通用文案，详情仅进日志；上游错误做映射。

**BUG-05 入库失败的来源永远卡在 PARSING，且每次失败新增一条孤儿行**
embedding/解析失败后来源状态从不回写 FAILED：手动文本与文件来源在 UI 与接口上持续显示"解析中"（KB-36/41、DOWN-03，id 3/4/6/8/9 等），十余分钟后复查仍为 PARSING；每次失败尝试都多一条垃圾行。且执行顺序上 embedding 同步调用在 MinIO `putObject` **之前**（MinIO 停机时报错与开机时完全一致，DOWN-01），导致 MinIO 故障被上游错误掩盖、对象未落盘但行已建。UI 侧虽按 capability 置灰，但 API 直调仍会产生孤儿行。
修复方向：失败回写 FAILED（含失败原因）或先建行后异步处理并回写状态；API 入口在 embedding 未配置时直接业务拒绝，不建行；调整顺序使存储失败可被观测。

### P2

**BUG-06 登出不撤销已签发的 Access Token**
登出后旧 Access Token 在 30 分钟有效期内调 `/user/me` 仍返回 200（AUTH-31c、RED-14）。Refresh Token 在登出后确实被撤销（RED-13 复用被拒，此项合格）。若按"登出即下线"语义预期，Access 侧需要黑名单或版本化失效。

**BUG-07 章节更新乐观锁可被绕过（不带字段即无条件覆盖）**
带 `expectedContentRevision` 时陈旧版本正确返回 409（CH-08/09）；但不传该字段时无条件覆盖保存（CH-10、BOOK-35）。前端编辑器会带该字段，UI 主路径不受影响，但 API 直调/旧客户端可静默覆盖他人正在编辑的章节（与 version-aware editor 的设计目标冲突）。

**BUG-08 章节边界校验大面积缺失**
- 空标题章节可创建且可发布（CH-01、FIN-08），与标题超长有校验（50 字，CH-02）形成不一致；
- 章号 `0` 与负数被接受，发布后被静默重排为 2、3（BOOK-29/30→BOOK-37/42），用户以为写的章号与落库不一致；
- 空正文、缺正文字段均可建稿（CH-04/05），可发布空章。

**BUG-09 旧版 SSE 接口默认必崩且错误格式不一致**
`/activate` 等旧接口在未传 `chapterId` 时于 `NovelAICreationService.java:79` 以 null 会话参数触发断言崩溃，返回 `50000 value cannot be null`（PIPE-12）；带 chapterId 时流内错误以 HTTP 200 的 JSON 信封混入（PIPE-14，根因为 embedding 401 无降级）。控制器层明明允许 chapterId 为空（走 `requireOwnedBook` 分支），服务层却以之为必填。

**BUG-10 书架接口信任请求体 `userId`，可把书塞进他人书架**
A 以 `{bookId, userId:13}` 调用加入书架，返回新行且 B 的书架确实多出一本（SHELF-05→SHELF-07）。应只认登录态。

**BUG-11 孤儿数据防线缺失（多处"不存在的父体"也放行）**
- 给不存在的书 `999999999` 建知识库成功（KB-05）、加规则豁免成功（GOV-10，含 BUG-02 同源）；
- 角色关系可指向不存在的角色（REL-03）、强度 `99` 越过前端约定的 0–9（REL-04）；
- 作者邮箱不校验格式，`not-an-email` 可落库（AUTHX-05）；
- 角色年龄无应用层校验，越界直达 DB 约束并泄露（CHAR-06/07，泄露面归 BUG-04）。

**BUG-12 Wiki Bootstrap 非原子：报失败但数据已部分创建**
两次 Bootstrap 均返回 50000（embedding 401 原文），但角色页与世界观页实际已创建（WIKI-02~04）。客户端看到失败、服务端却已写入，重复点击行为不可预期；虽页面本身幂等去重，但请求级语义自相矛盾。

**BUG-13 超大文件上传以连接中断结束，无结构化错误**
10MB+1B 上传时浏览器直接 `TypeError: Failed to fetch`（KB-50）：`MaxUploadSizeExceededException` 发生在 multipart 解析阶段，连接被中断，前端只能报网络错误（Multipart 上限为配置 10MB，与前端预期不一致需明示）。

### P3

**BUG-14 错误语义不一致**
不存在的资源在阅读侧多处返回 `code:200, data:null`（查不存在书 BOOK-13、读不存在章节 BOOK-47、定位不存在实体 WIKI-10、成本汇总不存在书 GOV-03），而创作侧同类问题返回 40400；书架加入 bookId=0 的文案为"请先登录再加入书架"（SHELF-04），与真实原因无关；分页 `pageSize=100000` 返回无文案 `40001`（BOOK-25）。

**BUG-15 角色搜索 LIKE 通配符未转义**
搜索 `%` 与 `_` 均命中全部角色（CHAR-12、RED-17）。SQLi 载荷本身安全（CHAR-11 返回 0 条），属搜索语义缺陷。

**BUG-16 草稿书元数据可被任何登录用户读取**
未发布（bookStatus=0）书籍经 `/creation/bookInfo/id` 可被他人读到完整信息（BOOK-12）。阅读侧公开接口未区分草稿/已发布可见性；建议按发布状态收敛。

**BUG-17 文档端点未授权暴露且缺 CSP**
未带 Token 可拉取完整 OpenAPI 文档（59KB，`PROBE api-docs-noauth`）与 Knife4j 页；响应头有 `X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`，但无 `Content-Security-Policy`。Token 存 localStorage（`novel_immersion_access_token`），当前受测渲染路径均正确转义，但一旦出现 XSS 影响面会被放大。文档公开为现有配置行为，生产环境建议收敛。

**BUG-18 整书创作功能关闭时前后端状态不一致**
`novel.book-creation.enabled=false` 时整书路由整体不注册（WB-01/02 得到 Spring 默认 404 错误格式），但前端 `/creation/:id` 页面仍渲染"导演工作区"且无功能关闭提示，用户操作只会得到 404。

**BUG-19 分页参数静默钳制行为不一致**
`pageNum=0/-1` 被钳到首页（可接受但无提示）；`pageSize=-5` 返回全部 15 条而 `pageSize=0` 返回空集、`100000` 报 40001（BOOK-21~26）；排行榜 `limit=-1/100000` 静默取默认/全量（BOOK-51/52）。

**BUG-20 阅读量上报无去重，API 可刷榜**
同一章节连续两次上报 visitCount 从 0→2（BOOK-44~46）。前端正常路径每打开一次报一次，但接口层无频控/去重，榜单可信度靠前端自觉。

**BUG-21 仓库缺本地基础设施一键搭建**
无 docker-compose，MinIO 需手工补容器（且本轮官方镜像拉取故障需绕行）。建议补 `docker-compose.yml`（PG/Redis/Kafka/MinIO + healthcheck）与 `application-dev` 的 MinIO 端点说明，避免下次"本地连不上"重演。

**其它小记**
- 工作台用户菜单头像位显示用户 ID 数字（如"12"）而非昵称首字（UI 快照）。
- `POST /api/character-relationship/add` 成功时 `data.id` 为 null（REL-01），调用方拿不到新关系 id。
- FAST 异步任务完成后 run 汇总的 `succeededNodes` 为空而 artifacts 有 WRITING 记录（PIPE-18），断点续跑观测口径不一致（低优）。
- 前端单测多处 `onBeforeUnmount` 活动实例警告（测试卫生，不影响结果）。

---

## 4. 修复清单（建议顺序）

| 优先级 | 编号 | 涉及文件（线索） | 修复方向 | 回归测试点 |
|---|---|---|---|---|
| P1 | BUG-01 | `CustomizeKnowledgeBaseController.java:37`、`lingmo-web/src/api/knowledge.ts:40` | 给 `MultipartFile` 参数显式标注 `@RequestParam("file")`（或统一改前端字段名） | UI 上传 txt/md 走通；字段名契约进接口文档 |
| P1 | BUG-02 | `CostLedgerController`、`RuleExemptionController`、`ReviewQueueController` | 注入并复用既有 `BookOwnershipService` 做归属校验；裁定接口对不存在项返回 40400 | B 读/导/改 A 的成本、豁免、裁定一律 403；不存在项裁定返回业务错误 |
| P1 | BUG-03 | `KnowledgeBaseController` / `KbSourceService.removeSource` | 删除来源前校验 `source.userId` 或所属书归属 | B 删 A 来源被拒；A 删自有来源正常 |
| P1 | BUG-04 | `exception/ExceptionHandler` 及各 service | 未知异常统一脱敏；上游（embedding/Tika/PSQL）异常映射为业务文案，详情只进日志 | 年龄越界、空文件、非数字 ID、上游 401 四个场景响应不再含类名/SQL/上游原文 |
| P1/P2 | BUG-05 | `service/ingest/*`、`KbSourceService`、Kafka 消费侧 | 失败回写 FAILED+原因；embedding 未配置时入口直接拒绝；存储与向量化解耦（先落盘后处理） | 断开 embedding 再上传：无新增 PARSING 行；UI 显示失败态；恢复后可重试成功 |
| P2 | BUG-06 | `UserInfoService.logout`、`AuthInterceptor` | Access Token 黑名单（Redis 至过期）或 token 版本号失效 | 登出后旧 Access 立即 40100；新登录不受影响 |
| P2 | BUG-07 | `CreationBookController.update` | `expectedContentRevision` 改为带正文更新必填（meta-only 更新除外成文） | 陈旧/缺失 revision 更新正文均 409 |
| P2 | BUG-08 | 章节服务 `addChapter/updateChapter` | 校验：标题非空、章号 ≥1、发布时正文非空 | 空标题/0 章号/负章号被业务拒绝且文案明确 |
| P2 | BUG-09 | `NovelAICreationService.java:79`、旧版 SSE 异常处理 | chapterId 为空时生成会话 id 或不传该 advisor 参数；SSE 错误走标准错误事件 | 无 chapterId 的 activate/polish 可正常流式；embedding 故障时流内错误格式统一 |
| P2 | BUG-10 | `BookShelfController.add` | 忽略 payload `userId`，只用登录态 | 塞他人 userId 不改变他人书架 |
| P2 | BUG-11 | 建库/豁免/关系/作者服务 | 父体存在性校验；关系两端角色存在且强度 0–9；邮箱格式校验；年龄 0–150 应用校验 | 幽灵书建库/豁免被拒；非法关系/邮箱/年龄被业务拦截 |
| P2 | BUG-12 | `WikiBootstrapService` | 事务边界收敛或分段落账并在响应中区分"已创建页数/失败段" | embedding 失败时响应与落库状态一致（全成或明确部分成） |
| P2 | BUG-13 | `application.yml` multipart、前端上传错误处理 | 超限时返回结构化错误不可达已是已知限制；前端对网络中断兜底提示"文件超过 10MB" | >10MB 文件 UI 提示明确，不出现无信息网络错误 |
| P3 | BUG-14/19 | 各 Controller 参数校验与信封约定 | 统一"不存在"语义（40400）；分页参数钳制规则成文（如 pageSize 上限 100、负数归一到默认） | 非法分页/不存在资源各页表现一致 |
| P3 | BUG-15 | 角色搜索实现（MyBatis LIKE） | 转义 `%/_/\` 并用 ESCAPE 子句 | 搜 `%`/`_` 只命中字面包含者 |
| P3 | BUG-16 | `bookInfo/id` 阅读侧接口 | 草稿书仅作者可见，已发布才公开 | 他人读草稿书元数据 404/403 |
| P3 | BUG-17 | `WebMvcConfig` 排除路径、`SecurityHeadersFilter` | 生产关闭文档或加鉴权；响应头补 CSP（至少 `default-src 'self'`） | 未授权访问文档被拒；安全头齐全 |
| P3 | BUG-18 | 整书 Controller 条件装配、前端 `BookCreationView` | 功能关时前端页面显式提示未启用或隐藏入口 | disabled 下打开整书页有明确提示，非静默 404 |
| P3 | BUG-20 | `ReadingController.read/increment` | 同用户同章短窗口去重（如 Redis 节流） | 连点不刷数；不同用户正常计数 |
| P3 | BUG-21 | 仓库根 | 新增 `docker-compose.yml` 与本地启动说明（含 MinIO endpoint 注入方式、大文件上限、embedding key 要求） | 新人按文档一次起齐环境 |

---

## 5. A 组测试中验证通过的关键项（节录）

- 认证全链路：注册校验（短密码/不一致/空账号/超长账号/中文密码）、重复注册、登录防枚举（不存在用户与错密码同文案）、SQLi 登录载荷无效、Token 篡改与 `alg=none` 拒绝、Refresh 轮换且旧 Refresh 复用被拒、mass-assignment（塞 `account/password/role/userId`）不生效、昵称 1–20 与性别枚举校验（AUTH-01~33）。
- 书籍与章节主流程：建书校验（空/超 100 字被拒）、同章号重复 409、给不存在的书加章 404、发布幂等、空发布被拒、目录/内容/排行/分类全链路可用（BOOK-01~52）。
- 归属防线（创作主链完整）：B 更新/新增/发布 A 章节、B 删 A 角色卡、B 删 A Wiki 页、B 对 A 书生成流水线、B 查 A 流水线任务——全部 403（RED-01~06、PIPE-04/13/20）。与 BUG-02/03/10 的缺口形成对照。
- 输入防线：异步流水线空输入、非法 mode、章节不属本书均在模型调用前拒绝（PIPE-01~06）；畸形 JSON/数组体/空 body 统一 40000（BAD-01~03）；登录页守卫与回跳保持、开放重定向不成立（外站 `redirect` 落回工作台）。
- 流水线真实链路：FAST 异步任务 COMPLETED，终稿/运行汇总可读（PIPE-07/15/17/18）。STANDARD/REFINED/PRECISE 与同步 SSE 未在本轮消耗真实模型额度，建议修复后回归时各跑一轮小字数。
- 渲染安全：书名 `<svg onload=alert(1)>`、简介 `<script>`、短昵称 `<svg onload=1>` 三处载荷在工作台/详情/个人主页均被转义（`onload` 元素数 0）。
- UI 全流程冒烟：登录、注册、建书对话框（创建后进创作台，toast 正常）等 16 条路由全部可达渲染，未知路由走自定义 404 页；知识库页在 embedding 未配置时正确置灰"入库"并隐藏文件入口（UI 门禁正确，问题在 API 直调，见 BUG-05）。
- MinIO 容器本体：S3 写入/读取/列表/删除、匿名拒绝、错密钥拒绝、停机恢复后数据持久（探针脚本两轮）。

## 6. 测试数据与证据留存

- 数据：测试账号见 §1；测试书 id 11–17（含 UI 创建书 17）、知识库若干（bookId=11 下同名测试库多份，系中断重跑所致）、卡 PARSING 的来源 id 3/4/6/8/9 等、角色卡 3 张、Wiki 页（雾港码头 id 610 等）、流水线任务 43、豁免中的 RC-RED 为 B 越权写入的留痕。均可按 `qa-` 前缀与本报告辨识，未清理以便回归。
- 证据截图（本地 ego 目录，非仓库内）：
  `C:\Users\admin\ego\lingmo-qa-20261208\shots\`（`xss-book-detail.png`、`kb-page-before-upload.png`、`kb-page-after-upload.png`、`kb11-page.png`、`kb11-after-ingest.png`）
- 脚本轮次文件在同一 ego 目录（`round-01` ~ `round-12`、`minio-probe.py`），用例 id 与 §3 编号中的证据 id 对应。
- 运行中状态：后端（8088）、前端（5173）、`lingmo-minio` 容器保持运行；后端以 `--minio.endpoint=http://127.0.0.1:9001` 启动，重启时需带此参数（或写入 dev 配置）。

---

## 7. P1 修复记录（2026-12-08，当日续修）

范围：BUG-01 ~ BUG-05（含随之堵住的幽灵书豁免、年龄异常泄露）。P2/P3 未在本批内。未提交代码，仅工作区修改。

| 编号 | 修复 | 验证 |
|---|---|---|
| BUG-01 | `CustomizeKnowledgeBaseController.uploadFile` 显式绑定字段 `file`，保留 `multipartFile` 历史字段兜底 | 新增 `CustomizeKnowledgeBaseControllerTest`（3 例）；运行时字段 `file` 上传不再报参数错误（REG-01/02） |
| BUG-02 | 成本/豁免/人审三控制器注入 `BookOwnershipService` 全入口校验；`WikiConflictService.resolve`/`PendingAssertionService.resolve` 改为带 bookId 并在服务层校验存在性与归属（不存在/跨书统一 40400）；safety/unmet 补 bookId 一致性 | 新增 `CostLedgerControllerTest`、`RuleExemptionControllerTest`、`WikiConflictServiceResolveTest`，扩展 `ReviewQueueControllerTest`/`PendingAssertionServiceTest`；运行时 REG-04~09 全过 |
| BUG-03 | `KnowledgeBaseServiceImpl.listSources/removeSource` 加所有者校验（删除先加载来源再验权） | 扩展 `KnowledgeBaseOwnershipTest`；运行时 REG-06/07 全过且素材完好 |
| BUG-04 | `ExceptionHandler`：RuntimeException 通用脱敏文案；新增类型不匹配→40000「请求参数类型错误」、数据完整性→40000「请求参数不合法」 | 扩展 `ExceptionHandlerTest`（MockMvc 三场景）；运行时 REG-10/11 全过 |
| BUG-05 | 入库失败 `markFailed` 回写 FAILED；embedding 未配置时建行前拒绝（与 capability/UI 口径一致）；空文件/Tika 失败业务化；`EmbeddingIndexService.indexSourceContent` 加事务（删旧+写新原子化） | 扩展 `CustomizeKnowledgeBaseUploadTest`（4 例）；运行时 REG-03/03b：拒绝且来源数不变（5→5） |

- 测试：后端全量 `mvn test`——**990 tests，0 failures，0 errors，3 skipped**（较基线 962 新增 28 例）。
- 运行时回归：重打包 jar 并重启后端（8088，`--minio.endpoint=http://127.0.0.1:9001`），ego-browser 复跑 REG-01~11 共 16 条断言，**16/16 通过**。脚本：`round-13-regression.mjs`。
- 残留说明：
  - `indexSourceContent` 的 `@Transactional` 使 chunk 行删除/插入可随异常回滚；pgvector 向量写入与 chunk 同数据源，但其 `doAdd` 内部事务边界以框架实现为准，向量侧的原子性建议在后续批次用真实 embedding 再做一次"失败重传旧内容保留"验证。
  - 全局脱敏后，原先靠 RuntimeException 文案透传的个别内部提示（如 FileUtil 的"文件上传失败"）会统一为"系统异常，请稍后重试"；有意给用户看的文案应走 `BusinessException`（控制器/服务层既有业务文案不受影响）。
  - 工作区另有与本批无关的既存未提交改动（整书创作相关文件等，修复前已存在），本批未触碰。

---

## 8. P2 修复记录（2026-12-08，当日续修，含 Token 无感刷新专项）

范围：BUG-06 ~ BUG-13 按推荐口径落地（严格原子轮换 / 黑名单 fail-open / Bootstrap 未配置跳过分块）。未提交代码。

### Token 无感刷新（专项核查结论 → 已修）
核查实证（修复前）：串行轮换与旧令牌复用拒绝正常，但同一 Refresh Token 五并发有 4 个成功（非原子轮换双花）；登出黑名单只写不查（拦截器从未读取）；前端刷新瞬时失败即清令牌登出、多标签无协调互清。
修复：
- 后端刷新改原子消费（Redis `GETDEL`，`ValueOperations.getAndDelete`），并发同令牌只有一个能成功，并从用户令牌集合摘除旧成员；空 payload 防护。
- `AuthInterceptor` 验签后查登出黑名单（命中 40101）；Redis 故障 fail-open 放行并告警。
- 前端 `http.ts`：刷新区分确定性失败（业务码拒绝，不重试）与瞬时失败（网络异常/5xx，重试一次）；Web Locks 跨标签串行化 + 旧令牌已更新则短路成功；清令牌前比对来源令牌（别的标签刷新的新令牌不误清）。SSE 共用同一刷新入口并传入其旧令牌。
运行时回归：同令牌 5 并发恰好 1 成功、旧令牌复用 40100、登出后旧 Access 立即 40101、另一会话不受影响（REGA-01~05）。

### 其余 P2
| 编号 | 修复 | 运行时证据 |
|---|---|---|
| BUG-07 | 带正文更新强制携带 `expectedContentRevision`；仅元数据更新可不带（带了仍校验） | REGB-01/02：缺版本 40000、带正确版本 200 |
| BUG-08 | 显式负章号拒绝（`0`/未传仍自动编号——这是前端新建章节依赖的既有协议，有专门测试佐证）；更新时标题不可清空；发布增加空标题兜底拦截（空正文/非法章号原本已有拦截） | REGC-01 负章号 40000 |
| BUG-09 | 旧版 SSE 会话 id 缺省回落书籍级；embedding 未配置时不挂 RAG advisor（纯聊天降级）；`buildSystemPrompt` 对 null creationType 空安全 | REGD 重试通过：无 chapterId 时正常出流（模型端首字约 8 秒，前两次慢/限流超时后重试成功） |
| BUG-10 | 书架只认登录态，忽略请求体 userId；错误文案区分未登录/书籍不合法 | REGE-01/02：条目只进 A 书架 |
| BUG-11 | 建知识库关联书籍时校验归属（幽灵书 40400）；忽略客户端 userId（修原疑似写反的判断）；关系两端须存在且属同书、强度 0–9（控制器与 `replaceOutgoing` 双路径）；邮箱格式校验；年龄 0–3000 应用层前置校验 | REGF-01/02/03 全过（强度以字符串雪花 ID 复测命中正确文案） |
| BUG-12 | Bootstrap 与 capability 同口径：embedding 未配置时只建页、跳过分块并如实返回 `settingChunks=0`，不再 500 半成品 | REGG-01：200 且 `settingChunks=0` |
| BUG-13 | 新增 `UploadSizeGuardFilter`：按 Content-Length 预检超限，排空已声明请求体（上限 4 倍内）后回结构化信封 40000；超 4 倍直接短路；无长度头（分块）仍走框架默认处理 | REGH 重试通过：11MB 经 Vite 代理拿到 40000 信封而非连接中断 |

### 验证与残留
- 后端全量：**1016 tests，0 failures，3 skipped**；前端：**409 tests 全过 + type-check 通过**。
- 运行时回归（新 jar 重启后端后，ego-browser）：首轮 14/16，D（模型端瞬时慢）与 H（边传边拒）重试后通过，强度项以字符串 ID 复测通过——最终 16/16 断言等价通过（脚本 `round-15/16/17`）。
- 残留/口径说明：① BUG-12 未做整单事务回滚（已配置但中途失败仍可能部分落页，概率低且幂等可重跑）；② BUG-13 对无 Content-Length 的分块上传无预检能力，靠框架兜底；③ 登出仍撤销该用户**全部**会话的 Refresh Token（既有语义未变），Access 黑名单只撤销当前令牌；④ 工作区既存无关改动（整书创作等）仍未触碰。

## 9. P3 修复记录（2026-12-08，当日续修）

范围：BUG-14（剩余部分）~ BUG-21 及三条小记。未提交代码。

| 编号 | 修复 | 运行时证据 |
|---|---|---|
| BUG-14 | 不存在的书籍/章节内容/Wiki 定位统一 40400（成本 40400 已随 P1 归属校验生效、书架文案已在 P2 分开）；`pageSize=100000` 的 40001 为既有反爬阈值（>50）保留并在 BUG-19 中说明 | P14-01/02/03 |
| BUG-15 | 角色搜索 LIKE 转义 `%/_/\` 并显式 `ESCAPE '\'` | P15-01：搜 `%` 返回 0 条（修复前命中全部） |
| BUG-16 | `/creation/bookInfo/id`：无已发布章节的作品仅作者可见，他人统一 40400；已发布作品任何登录用户可读 | P16-01/02/03 |
| BUG-17 | 安全头补 CSP（`default-src 'none'; frame-ancestors 'none'`，仅非文档路径）；文档路径免鉴权改为仅非 prod 环境（`WebMvcConfig.docExclusions` 按 prod 画像收敛） | P17-01/02（API 有 CSP、文档页豁免）；prod 收敛有单元测试，dev 运行时文档仍可达 |
| BUG-18 | 整书页加载时探测 runs 接口，404 时显式展示"整书创作功能尚未启用"并引导去章节创作台，不再空白面板 | WHOLEBOOK-DISABLED-NOTICE=true |
| BUG-19 | 分页归一：`pageNum<1` 钳到 1；`pageSize<1` 参数错误（此前负数被 MyBatis-Plus 当不限量）；`>50` 的反爬拒绝为既有设计保留 | P19-01/02 |
| BUG-20 | 阅读计数同用户同书 10 分钟去重（Redis `setIfAbsent`）；公开端点由控制器解析 Bearer 传入用户 ID（拦截器不解析公开路径，首轮回归据此暴露并修复） | P20 复测：同用户连报 +1、异用户再 +1 |
| BUG-21 | 新增根目录 `docker-compose.yml`（PG/pgvector、Redis、Kafka、MinIO + 健康检查）与 README 说明，含 9000 占用时的改法 | `docker compose config` 校验通过 |
| 小记 | 关系新增返回数据库 ID（未回填时按业务键回查补齐）；run 汇总 `succeededNodes` 无 checkpoint 时回落产物阶段；工作台头像改昵称/用户名首字（原显示用户 ID 尾数） | P-MINOR-01/02、AVATAR-TEXT="Q" |

- 测试：后端全量 **1032 tests，0 failures，3 skipped**；前端 **410 tests 全过 + type-check 通过**。
- 运行时回归（ego-browser，脚本 `round-19/20`）：核心断言 15/15 + 头像/未启用提示 2/2；阅读去重首轮发现公开端点无上下文问题，修复后复测通过。
- 口径说明：
  - BUG-19 的 `pageSize>50` 拒绝（40001 爬虫异常）是既有反爬设计，本批保留，仅修复负数/零的未定义行为；
  - BUG-16 以"是否存在可读已发布章节"界定可见性，与 `bookStatus` 建书即 0 的既有模型保持一致；
  - 未处理项：Token 存 localStorage 的形态（需整站迁移 HttpOnly Cookie，超出本批范围，风险记录在 BUG-17）、前端单测 `onBeforeUnmount` 警告（仅测试卫生问题）。

---

## 10. 复测（2026-12-08 晚，embedding key 重置后真实链路验收）

- 环境：基础设施直连虚拟机 192.168.220.138（PG/Redis/Kafka/MinIO）；后端以含当日修复的新 jar 重启并开启整书与自主创作开关（本机 4397 端口被 TeleAgent 占用，改用 8088）；前端 Vite 5173。
- ENV-1（embedding 401）解除：\/knowledgeBase/capability\ 返回 \embeddingConfigured:true\。
- 知识库：文本入库与文件上传（BUG-01 修复后的前端 \ile\ 字段契约）均 READY；后端日志 \RAG 入库: bookId=21, kind=REFERENCE, chunks=1\（文件）与来源 READY；无 PARSING 孤儿行。
- Wiki：bootstrap 真实生成世界观页 1 + SETTING 分块 1（\kind=SETTING chunks=1\）；正典页清单 1。
- 整书真实链路（工作流模式）：规划真实生成 3 章（封港夜哨/门铃锈痕/第七级台阶）→ 确认 → 任务 12：试写首章 2078 字 → 续写第 2–3 章（2199/1713 字）→ READY，累计 52909 tokens；批量采用 3 章成功（draftId 50–52，run version 14）。章卡 qualityMode 含 REFINED×2+PRECISE×1，L6 提档真实路径随主线跑通。
- 检索：\/wiki/21/retrieve\ 200（本书无角色卡，无别名命中，符合预期）。
- 未覆盖：结算水位与 L2 重建门禁的真实链路（需改稿重结算或 whole-book IT）；A6 章末切换入口（已实现+单测，本轮未真实触发）；Access Token 30 分钟过期后旧 Refresh Token 返回空（轮换语义，前端持有新对）。

### 补充复测二（2026-12-08 深夜，A6 切换与分档）

- 新书《模式验收·雾港》（4 章规划，章卡质量档 REFINED/PRECISE/STANDARD/STANDARD）：
  - 任务 13（第 1–2 章）：REFINED 843 字 / 12449 tokens；PRECISE 739 字 / 15961 tokens（双稿择优真实执行）；采用 2 章（draftId 53–54）。
  - A6 真实触发：采用后携带 \sourceRunId=13 + expectedSourceVersion\ 创建后继任务 14，来源归档（CLOSED/SUPERSEDED），后继从第 3 章继续；结算水位门禁直接放行（未滞留 SETTLEMENT）。
  - 任务 14（第 3–4 章，STANDARD）：931 字 / 14714 tokens 与 460 字 / 2180 tokens；采用 2 章（draftId 55–56）。
  - 分档同书对照样本：REFINED ≈ 14.8 tokens/字、PRECISE ≈ 21.6 tokens/字、STANDARD ≈ 15.8/4.7 tokens/字（章间差异含上下文长度，仅作样本）。
- 仍未覆盖：L2 重建标记（mark/clear）的真实链路（需改稿重结算或 whole-book IT）、同步 SSE。
