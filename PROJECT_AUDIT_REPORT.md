# 项目全面审查报告（PROJECT_AUDIT_REPORT）

What this repo does: 灵墨是一个多智能体长篇小说创作平台：Spring Boot 3.4 后端（`lingmo-server/`，578 个主 Java 文件、约 52,000 行）加 Vue 3 前端（`lingmo-web/`，约 22,500 行生产代码）。核心是「Planner→Writer→Critic→Polisher」四档流水线（SSE 与 Kafka 异步两种）、整书自动创作（导演/章节 worker/结算，默认关）、世界状态账本、规则引擎、RAG 知识库和常规的书城/阅读/用户体系。

**假定的负载**：多用户在线平台——多人同时登录、读书、创作，多个后端进程共享 PostgreSQL/Redis/Kafka。整书创作默认关（`application.yml:102` `novel.book-creation.enabled=false`），相关问题标为「潜伏」；旧链路与 RAG 问题现在就生效。

**审查方法**：先画地图（README、`pom.xml`、`package.json`、`application.yml`、`docker-compose.yml`、27 个 Controller、212 个后端测试类、93 个前端 spec），再精读高风险路径（鉴权、登录/找回密码、文件上传、用户自配模型 Key、Kafka 消费者、结算、RAG 检索）。每条结论都给了具体触发场景；说「未用」之前全仓 grep 过（含测试与配置）。**本次只写了本报告一个文件，没有改任何代码或配置。**

规模速览：后端主代码 578 文件/51,916 行（其中 `pojo` 163、`mapper` 72），测试 212 文件/32,194 行，前端生产 147 文件/22,510 行、spec 93 个/9,520 行。最大文件：`WholeBookRunPanel.vue` 1,412 行、`CreatorView.vue` 1,205 行、`BookInfoServiceImpl.java` 906 行。

---

## P0 — 上线前必须处理

### 1. **默认密钥可直接运行，知道仓库的人可以伪造任意登录**（P0，条件性）
`lingmo-server/src/main/resources/application.yml:37,42,95-96,121`；`lingmo-server/src/main/java/com/linpj/novel/create/utils/JwtUtils.java:31-35`；`docker-compose.yml:11,14,26,28,68,70-71`

- **What this is:** 没放 gitignored 的 `application-dev.yml` 时，程序用仓库里写死的默认值启动：Postgres/Redis 密码 `123456`、MinIO `admin/admin123`、JWT 签名密钥是一串公开字符串。`JwtUtils` 构造时不检查长度、不检查是不是默认值（上面已逐行核对）。
- **Problem:** 任何读过仓库的人都能用公开密钥签出任意 `userId` 的 HS256 token，冒充任何用户（包括作者的书稿数据）；若 5432/6379/9000 端口能被外网摸到，数据库、Redis、MinIO 也裸奔。`docker-compose.yml` 默认口令与此对齐且绑定所有网卡。
- **Fix:** 全部改成 `${VAR:}` 无默认值占位（JWT、数据库、Redis、MinIO），启动时空/短/等于已知默认值就直接退出；compose 用 `${VAR:?required}`。改密码学库时一并处理（见第 16 条）。
- **If we skip it:** 如果生产已经用环境变量覆盖了每一项，本条降为加固项；如果没有，按「密钥已泄露」处理，轮换全部四个密钥。

## P1 — 严重（数据丢失或安全绕过，现在或开启整书后立刻发作）

### 2. **改密码、删号、重置密码后，旧 access token 仍有效 30 分钟；重置手册写错了要删的 Redis key**
`lingmo-server/src/main/java/com/linpj/novel/create/service/impl/UserInfoServiceImpl.java:338-341,422,112-117,240-244`；`lingmo-server/sql/password_reset_requests.sql:13-14`；`application.yml:123`

- **What this is:** 改密和删号只吊销 refresh token；运维手册让运维删 `refresh_token:<userId>`。
- **Problem:** 受害者改密码踢不掉偷 token 的人（access token 还能用满 30 分钟）；真实 key 是 `refresh_token:<token>` 加集合 `user:refresh_tokens:<userId>`，照手册删等于没删，7 天的偷来 refresh token 继续有效。
- **Fix:** 改密/删号时把当前 access token 拉黑（或加 token 版本号在拦截器里查）；手册改成按 `user:refresh_tokens:<id>` 迭代删除。
- **If we skip it:** 账号被盗后的自救流程实际无效。

### 3. **章节结算把 Wiki 整理失败也标成 DONE，事实账本静默过期且永不重试**
`lingmo-server/src/main/java/com/linpj/novel/create/bookcreation/ChapterSettlementService.java:88-94`；`.../worldstate/WikiCuratorService.java:79-82,93-96,168-177`

- **What this is:** 结算三阶段：核心、RAG、Wiki。Wiki 的 `curate()` 内部吞掉所有异常返回 0，结算只要它「正常返回」就标 `wiki_status=DONE`。
- **Problem:** 整理模型的 LLM 或向量服务短暂挂一次，这章的 Wiki 页和 SETTING 切块就永远旧了，`due()` 再也不会重试——而旁边的 RAG 阶段有正确退避。前提：整书开启后发作（潜伏）。
- **Fix:** `curate()` 整体失败和重索引失败时抛异常，走结算现成的 `failProjection` 记录 FAILED+退避。
- **If we skip it:** 长篇写到后面，世界状态账本悄悄和正文对不上，靠规则检查也查不出来源。

### 4. **旧异步任务可永久卡在 PENDING；批量消费者吞掉失败照常 ack，工作直接丢失**
`lingmo-server/src/main/java/com/linpj/novel/create/pipeline/PipelineEntry.java:125-132`；`.../pipeline/CreationEventProducer.java:23-26`；`.../consumer/CreationTaskConsumer.java:57-68,91-96,116-154`；`.../consumer/ChapterFinalizedConsumer.java:55-77,91-94`；`.../consumer/EventConsumer.java:64-75`

- **What this is:** 提交任务先插 PENDING 再 fire-and-forget 发 Kafka（不看发送结果）；启动恢复只管 RUNNING 任务。三个旧消费者逐条 catch 后整批 ack。
- **Problem:** 提交时 broker 挂了、或进程刚好死在状态翻转和发消息之间，任务永远 PENDING（接口却把任务号交给了用户）；瞬时失败被标 FAILED 并 ack，消息永不重投，正文投影和知识库摄取就此丢失。
- **Fix:** 旧任务复用现成的 `CreationOutbox`，或加定时扫描过期 PENDING 的 CAS 重投；消费者失败时 nack 而不是 ack（整书的 `BookChapterConsumer.java:42-46` 已经这样做，照抄）。顺带：`KbSourceService.markFailed` 在消费者路径上没人调用，失败的源永远卡在 PARSING。
- **If we skip it:** 用户等不到结果又没有任何报错；RAG 投影悄悄缺章。

### 5. **找回密码接口可以枚举账号是否存在，还能免费拿到在途申请号**
`lingmo-server/src/main/java/com/linpj/novel/create/service/PasswordResetService.java:17-19,38,46-55,77-85`；`.../config/WebMvcConfig.java:69`

- **What this is:** 申请单：不存在的账号每次返回一个新随机号；已存在且在途时返回库里存的那个号。设计注释说要防枚举。
- **Problem:** 匿名连调两次 `apply`，两次号相同 = 账号存在——注释的目标被自己的实现推翻。知道用户名就能拿到它的申请号并无限轮询状态，接口还免鉴权。
- **Fix:** 永远返回新的随机号，绝不返回在途的存量号；`apply`/`status` 按 IP 限流。
- **If we skip it:** 攻击者先批量试用户名建名单，再挑真实账号做撞库/社工。

### 6. **已删书和测试书仍能按章节号直读全文**
`lingmo-server/src/main/java/com/linpj/novel/create/service/impl/BookContentServiceImpl.java:36-67`；`lingmo-server/src/main/resources/mapper/BookChapterMapper.xml:30-41`；`.../service/impl/BookInfoServiceImpl.java:583-593,616-625`

- **What this is:** 公开接口 `GET /book/content` 只看 `book_content` 行在不在，不查父书状态；可读过滤在 mapper 里同样只有「有正文」。
- **Problem:** 作者删书、或 `is_test=1` 的测试书，用序号猜章节 ID 就能读全文，与「已删书全网隐藏」的注释矛盾；删书清缓存也没清正文缓存（1 小时）。
- **Fix:** 可读判断统一 join 父书：未删、非测试；删书时清正文缓存 key。
- **If we skip it:** 删掉的书还能被人读到、被爬走，测试书会混进榜单外流入公开渠道。

### 7. **RAG 检索每次模型调用都发上千次小查询（N+1），且全量拉取后在内存里截断**
`lingmo-server/src/main/java/com/linpj/novel/create/service/retrieval/RetrievalRouter.java:105,112-123,165-191`；`.../service/wiki/impl/WikiPageServiceImpl.java:158-162,314-319`；`.../agent/RagAdvisorFactory.java:77-86`

- **What this is:** 每次检索先加载全书 Wiki 页，再逐页查别名（1 页 1 次查询）；定位到页面后把该页所有 chunk 全查出来，limit 在内存里切。Writer/Critic 每次调模型都走这条路。
- **Problem:** 300 页的书、一章重写几轮，就是上千次小查询/章，先于任何 embedding 网络调用；`topK` 还不封顶（Controller 可传任意值）。
- **Fix:** 别名用一次 `IN pageIds` 查完（`WikiPageServiceImpl.java:314-319` 已有这个写法，照抄）；chunk 查询带 `IN ... LIMIT`；`topK` 封顶。
- **If we skip it:** 书越长创作越慢，慢的根源不在模型而在自己发的查询。

### 8. **整书冻结是 O(全书长度²)，采纳时锁住全书的草稿行、还把向量检索放进事务里做**（潜伏，整书开启后生效）
`lingmo-server/src/main/java/com/linpj/novel/create/bookcreation/BookCreationContextService.java:231-250,262-269`；`.../BookAdoptionService.java:78,85,89,106-107,196-206`

- **What this is:** 冻结上下文时把 1..当前章所有草稿的全文读出来反复 `plainText`，其实只用最后 3 章的摘录；采纳时 `REPEATABLE_READ` + 全书草稿 `FOR UPDATE`，然后逐章在事务里做余弦检索（含 embedding 网络调用）。
- **Problem:** 写到第 500 章，每次派发读约 500 份全文（1.5MB+）并解析；采纳 30 章时锁住 500 行草稿、耗时=30 次冻结的数据库+网络往返，期间同书的编辑和发布全部阻塞甚至死锁超时。它其实只需要 `id, number, content_revision` 做未变证明，全文只有最后 3 章和越界行才要。
- **Fix:** 冻结只投影修订号列；采纳先在事务外跑完 `freeze()`/检索，再进短事务只锁真正引用的草稿行。
- **If we skip it:** 整书开到几百章后单章派发越来越慢、采纳越采越容易卡死整本书。

## P2 — 应该修复（可刷量、可打满、或关键逻辑没测）

### 9. **结算恢复被一本卡死的书饿死，其他书永远排不到**
`lingmo-server/src/main/resources/mapper/BookSettlementMapper.xml:81-91`；`.../bookcreation/BookSettlementMapper.java:44-50`；`.../ChapterSettlementRecovery.java:30-38`（潜伏）

- **What this is:** `due` 按 `book_id, ordinal` 取前 20 条，前置章 FAILED 也算阻挡；恢复在调度线程上严格串行（含 Wiki 的 LLM 调用）。
- **Problem:** 第 1 章核心终局 FAILED 后，它后面 2..100 章永远 PENDING，还把每 10 秒的 20 个名额占满；`book_id` 更大的书的到期行永远取不到。全站结算就停在这一本上。
- **Fix:** `due` 的 SQL 里用 `NOT EXISTS` 排除有未结算前置的行；或按书取最早一条（`DISTINCT ON (book_id)`），一本书不许霸占整批。
- **If we skip it:** 一本坏书拖死全站正典/RAG 投影，日志还看起来很安静。

### 10. **阅读计数：匿名可无限刷榜，且非原子的「读出-加一-整行写回」**
`lingmo-server/src/main/java/com/linpj/novel/create/service/impl/BookInfoServiceImpl.java:638-655`；`.../controller/ReadingController.java:200-215`

- **What this is:** 公开计数接口对未登录调用跳过 10 分钟去重；计数本身是先读实体、+1、再 `updateById` 写整行。
- **Problem:** 脚本循环 `POST /book/read/increment` 就能把任意书刷上榜；两个读者并发时各写 n+1，丢计数；更糟的是计数写回的旧实体可能覆盖作者同时在改的字段。
- **Fix:** 一条原子 `UPDATE ... SET visit_count=COALESCE(visit_count,0)+1`（同文件日统计 `:664-668` 已是正确写法）；匿名按 IP 去重/限流。
- **If we skip it:** 榜单可刷、计数不准、极端情况下作者的编辑被一个读数请求盖掉。

### 11. **公开分页不封顶：`pageSize=-1` 等于整表导出，还会被缓存 30 分钟**
`lingmo-server/src/main/java/com/linpj/novel/create/service/impl/BookChapterServiceImpl.java:34-55,74`；对比 `BookInfoServiceImpl.java:107-113,794-795`

- **What this is:** 章节分页把客户端的 `pageNum/pageSize` 直传 `Page<>`，没有同类代码已有的钳制；附件：`topK` 同样不封顶（`RetrievalRouter.java:105,133`），知识库分页同样问题。
- **Problem:** 未登录传 `{"bookInfoId":1,"pageNum":1,"pageSize":-1}`，MyBatis-Plus 把 ≤0 当不限量，整本书章节列表一次吐完并缓存；传 null 则 NPE 变 500。
- **Fix:** 把 `pageBookList` 的归一化（默认 20、上限 100、拒绝 ≤0）抽出来三处共用。
- **If we skip it:** 任意大书的完整目录可被一次请求拖走并占住缓存。

### 12. **JSON 请求体不限大小；文件摄取从头到尾不落地、无上限地堆在内存**
`lingmo-server/src/main/java/com/linpj/novel/create/service/impl/CustomizeKnowledgeBaseServiceImpl.java:99-127,76,91-95`；`.../consumer/EventConsumer.java:99-139`；`.../service/ingest/EmbeddingIndexService.java:203-215`；`.../config/UploadSizeGuardFilter.java:24,34-37`

- **What this is:** 全站没有 JSON body 上限过滤器（只有知识库 multipart 路径有个守卫）；文本知识库的 `content` 不限长直接切块+逐块 embedding（平台付费）；文件链路是下载整文件→Tika 抽全部文本拼一个 String→全部 chunk→一次 `doAdd` 向量写入；临时文件用 `deleteOnExit()`。
- **Problem:** 一个 50MB PDF 就是几百 MB 堆加一个巨型 embedding 请求（超时/超批）；并发 5 路乘上去；临时文件堆到 JVM 退出，反复传 10MB 文件能把临时盘填满；解压炸弹无文本上限无超时。
- **Fix:** 全局 JSON 上限（如 2MB）加到各文本入口的字段上限；抽取文本封顶；摄取按 100 chunk 分批落库+embedding；临时文件 `finally` 里 `deleteIfExists`。
- **If we skip it:** 单个作者就能靠大文件把实例打到 OOM，或把平台的 embedding 账单打爆。

### 13. **章节/设定切块写入非原子：删了旧向量、新向量写一半、删失败只打日志**
`lingmo-server/src/main/java/com/linpj/novel/create/service/ingest/EmbeddingIndexService.java:85-93,115-121,180-215,245-252`（潜伏，旧链路失败不重试见第 4 条）

- **What this is:** `indexChapter` 没有 `@Transactional`；逐行插 chunk，最后一次 `doAdd` 写全部向量；`deleteVectors` 失败只 `log.warn`。
- **Problem:** embedding 中途超时：旧向量已删、新行写了一半，READY 的部分行被当证据召回；就靠唯一索引防重复是「抛错」而不是串行化。
- **Fix:** 两个入口加 `@Transactional` 让 chunk 行原子；向量删除失败向上抛，别只记日志。
- **If we skip it:** 召回到一半新一半旧的证据，写作和审查被污染且不可见。

### 14. **7 个整书 Kafka 消费者零测试；唯一的集成测试从不进 CI；仓库没有后端/前端 CI**
`lingmo-server/src/main/java/com/linpj/novel/create/consumer/`（`BookBibleConsumer`、`BookContinuityConsumer`、`BookDirectorConsumer`、`BookReviewConsumer`、`BookRunConsumer`、`BookVolumeConsumer`、`EventConsumer` 全仓测试零引用）；`lingmo-server/src/test/java/.../WholeBookMigrationIT.java`（全仓仅 1 个 `*IT`）；`lingmo-server/pom.xml:331-356`；`.github/workflows/pages.yml:1-39`

- **What this is:** 整书核心逻辑测得不少（212 个测试类），但消息入口/适配层一行没测；唯一跑全量 SQL 迁移链的 IT 只有手动加 profile 才跑；唯一的 GitHub workflow 是发布静态页。
- **Problem:** ack/nack、消息解析、委托写错了，单测全绿、线上才炸；SQL 链断了要等部署才发现。
- **Fix:** 每个消费者一个 mock 核心的委派冒烟测试；加一个 workflow：后端 `mvn test` + 前端 type-check/unit/build，整书 IT 按周或手动触发。
- **If we skip it:** 最容易静默丢消息的那层（见第 4 条）恰好没有任何自动网。

### 15. **前端发现页列表有竞态：旧请求会把新结果盖回去、把别的分类拼进来**
`lingmo-web/src/views/Discover.vue:26-28,47-50,59-68,88-111,119-122,201`

- **What this is:** `loadBooks()` 没有序号/Abort 守卫，却被防抖、路由监听、分类切换、排序切换四路并发触发；加载更多时用 `[...books.value, ...records]` 拼接。
- **Problem:** 慢的旧请求后到，覆盖新分类的结果、提前清掉 loading；拼接时正好切了分类，上一个分类的一页被拼进新列表——用户看到似是而非的书单。
- **Fix:** 加序号计数器（同仓 `composables/useBookRun.ts:56-68` 已有现成模式，约 3 行）。
- **If we skip it:** 弱网下发现页随机串书，难复现难定位。

### 16. **DTO 校验注解全是摆设：没有 validation starter，也没有一个 `@Valid`**
`lingmo-server/src/main/java/com/linpj/novel/create/pojo/dto/UserRegisterRequest.java:15-23`（另 4 个 DTO 同）；`.../controller/UserController.java:36`；`lingmo-server/pom.xml:100-147`；`.../service/impl/BookInfoServiceImpl.java:237,245-246`

- **What this is:** 5 个 DTO 上有 `@NotNull`，但 `pom.xml` 没有 `spring-boot-starter-validation`，27 个 Controller 没有一处 `@Valid`；靠手工校验的路径也漏了字段（如 `createBook` 的书简介/方向无长度上限，与更新路径不一致）。
- **Problem:** 注解看起来在保护，实际全靠各 Service 自觉；哪天有人漏写手工校验就是无声的空值入库（历史上靠 `StrictStringDeserializer` 挡了一部分，这个设计是对的）。
- **Fix:** 加 validation starter，对认证/评论/标注 DTO 加 `@Valid`；补齐漏掉的字段上限。不要反过来删注解——删了等于放弃这层意图。
- **If we skip it:** 「看起来有校验」继续给人错误的安全感。

### 17. **jjwt 0.9.1：2018 年的版本 + 字符串密钥按 Base64 解码当签名密钥**
`lingmo-server/pom.xml:44,143-147,148-159`；`lingmo-server/src/main/java/com/linpj/novel/create/utils/JwtUtils.java:53,65`

- **What this is:** 全仓 JWT 只有一个文件在用，版本停在 0.9.1，`signWith(HS256, String)` 的旧 API 会把字符串当 Base64 密钥材料解码。
- **Problem:** 配置心智和实际密钥不一致（配合第 1 条更危险）；老版本 API 已废弃，升级时签名校验行为要重新验证。
- **Fix:** 升 jjwt 0.12.x（`jjwt-api/impl/jackson`），用原始字节构 `SecretKey`，启动时要求 ≥256 位；升级后可删 `jaxb-api/jaxb-impl` 两个垫片依赖。
- **If we skip it:** 密钥的真实字节不可预测，换密钥的仪式感大于实际效力。

## P3 — 有空再修（小问题、体验与瘦身）

### 18. **refresh token 存 localStorage（7 天）；登录回跳参数认 `//evil.com`**
`lingmo-web/src/utils/token.ts:5-6,23-27`；`lingmo-web/src/utils/http.ts:184`；`lingmo-web/src/views/LoginView.vue:36-37`（已核：当前前端没有 `v-html`/`innerHTML`/`eval`，此条是「将来有 XSS 时丢全套」，**待验证以后的渲染面**）

- **What this is:** access+refresh 都持久化在 localStorage；登录后回跳只查 `startsWith('/')`，`//evil.com` 也算站内路径。
- **Problem:** 任何未来的 XSS 立刻偷走 7 天有效的 refresh token；`//` 开头回跳在 Vue Router 里行为不对（抛错或怪跳转）。
- **Fix:** refresh token 改 `Secure; HttpOnly; SameSite` Cookie、access 只放内存（要动后端，非纯前端）；回跳额外拒绝 `//` 和 `/\`，并给回跳加一个测试。
- **If we skip it:** 现在没事，但每一个新组件都是在透支这个风险。

### 19. **文件类型只信客户端声明，不做 magic-byte 嗅探；扩展名白名单是死代码一条路走到黑**
`lingmo-server/src/main/java/com/linpj/novel/create/utils/FileUtil.java:48-66,260-292`；调用方 `UserInfoServiceImpl.java:348-355`、`BookInfoServiceImpl.java:346-353`

- **What this is:** 存文件时把客户端的 `Content-Type` 原样落 MinIO 并给永久公开 URL；后缀判断函数恒定返回同一类。
- **Problem:** HTML/polyglot 内容改名 `.png` 并声明 `image/png` 就能存下并被公开访问（根在「声明什么就是什么」）；EXIF 元数据保留。
- **Fix:** 在 `FileUtil` 里嗅探 magic bytes，由验过的类型导出 content-type，serving 时加 `nosniff`。Kafka 侧再加一步：校验对象桶和前缀属于本配置（`EventConsumer.java:77-114`，Kafka 现为 PLAINTEXT 无鉴权，本条当前只靠网络隔离，**待验证部署形态**）。
- **If we skip it:** 公开桶能变成托管恶意 HTML/脚本的跳板（取决于浏览器嗅探与 CSP，现有安全头已部分缓解）。

### 20. **巨型多职责文件 ×3、五个复制的轮询实现、24 个单实现接口**
`lingmo-web/src/components/base/WholeBookRunPanel.vue:1-806`（脚本 35 个函数：建/暂停/取消、活动轮询、连续性裁决、重试、卷评审、切 run 混在一起）；`lingmo-web/src/views/CreatorView.vue:1-840`（41 函数）；`lingmo-server/src/main/java/com/linpj/novel/create/service/impl/BookInfoServiceImpl.java:106-855`（展目 CRUD/封面/导出/发布/榜单/搜索 38 个方法）；轮询五份：`useBookRun.ts:38-68`、`useBookPlan.ts:45-76`、`useBookDirector.ts:37-70`、`useBookBible.ts:28-65`、`useAiCreation.ts:207-246`；后端单实现接口约 24 个（`service/*` 的接口+唯一 `*Impl`），真多实现的（`AgentTool` ×7、`ConsistencyRule` ×11）不受影响

- **What this is:** 三个上千行文件各管五六件不相干的事；轮询模式被抄了五遍；后端接口层基本是镜像的脚手架。
- **Problem:** 改一处怕碰另一处，测试只能整文件测；轮询五处行为不一致（已确认都带序号守卫，但错误处理是各写各的）；接口层不测试、不复用、纯转发。
- **Fix:** 按「不同的活」拆，不按行数：先把 `BookInfoServiceImpl` 的导出助手（`:378-467`）和 `CreatorView` 的自动保存簇（`:195-313`）机械搬出；轮询抽一个 `usePolling`（约 20 行）增量采用；单实现接口低收益，碰到再删，别搞大重构。
- **If we skip it:** 不会立刻坏；每次需求都更贵，bug 藏身处变多——这是可维护性债，不是功能 bug，优先级排最后是对的。

---

## 未编号的次要项（已核实存在，但排在 20 条之后）

- **整书每个 lease 续约都拿全局准入锁，心跳池只有 2 线程**（`BookChapterExecutionService.java:112-119`、`BookLeaseHeartbeat.java:28-49`）：数据库一卡，续约排队、租约过期、章节被另一实例重算（烧 token）。修复：`renew` 不拿准入锁（`claim` 才要），心跳池 ≥ worker 数。
- **Outbox 中继上限约 2 条/秒/实例**（`CreationOutboxRelay.java:29-53`）：5000 条突发要等 40 分钟以上。修复：一 tick 内循环 claim（上限 100 或时间预算）。
- **轮询接口逐行查库 + 同步列表无上限**（`BookCreationRunService.java:267,284-294` 每章 2 次查询、跑在长事务里被前端高频轮询；`ReadingSyncServiceImpl.java:75-102` N+1 且无 LIMIT）。
- **发布路径用 Redis `KEYS`**（`BookInfoServiceImpl.java:605,618`）：阻塞式全库扫描。修复：`SCAN` 或版本化 key。
- **录制归档每个模型调用重传整天文件**（`ModelCallLog.java:90`、`RecordingArchiver.java:42-47,69-99`）：无合并、单线程无界队列。修复：脏标记合并，最多一个待上传。
- **`locateByAlias` 未命中时全量扫两遍页表**（`WikiPageServiceImpl.java:261,268`）：新实体名最常见，正好命中。修复：装进局部变量用一次。
- **前端 SSE 每个 chunk 对全量文本重跑清洗（O(n²)）**（`sseReducer.ts:76-79`）；编辑器每次击键序列化整篇数词（`DraftPaper.vue:131-135`，复用已有 60ms 防抖即可）；普通 HTTP 请求无超时（`http.ts:175-196`，并入合并 signal 即可）。三条都是小胜，排在一起顺手改。
- **登录时序枚举 / 锁定 DoS / 黑名单 fail-open**（`UserInfoServiceImpl.java:92-101,130-161,195-197` 与 `AuthInterceptor.java:52-62`，均有注释说明的取舍）：不存在用户直接返回、存在用户付 BCrypt 费用，时序可区分（**待验证：生产时序信号强度**）；锁定只按账号键，5 次错试就把本人锁外；Redis 宕机时黑名单放行。修复：dummy BCrypt、锁定键加 IP、fail-open 加告警。
- **知识库删除非原子 + 按书清空会删掉别的知识库的源**（`KnowledgeBaseServiceImpl.java:225-241`）；**用户模型配置 find-then-insert/upsert 竞态**（`UserModelConfigService.java:96-155`，`version` 字段无 `@Version`，并发时报怪错或静默丢更新）。两个都加事务/`@Version` 即可，都很小。
- **前端死代码与死依赖**：未用依赖 `@tiptap/extension-character-count`（`package.json:20`，仅一处注释提到）、`pinia-plugin-persistedstate`（`package.json:29`，唯一 store 没有 `persist` 选项）、`openapi-typescript-codegen`、`jiti`（零引用）；死包装函数 `api/pipeline.ts:66-84` 五个遗留包装、`api/knowledge.ts:35,40,81,88`、`api/wholeBook.ts:253,609`、`api/governance.ts:39`、`utils/progressSync.ts:154`、`utils/token.ts:67-68` 的弃用别名；两份忘了从哪生成的声明文件 `lingmo-web/components.d.ts`（还声明了一个不存在的组件）、`auto-imports.d.ts`；零引用。删前请重跑类型检查和测试。
- **后端死代码与死依赖**：从未被调用的 `utils/AESUtils.java`（固定 IV、硬编码盐、`main()` 里-sample 密码，141 行）、空 Bean `memory/RedisChatMemory.java:9-13`、`constant/ApiRouterConsts.java:6-58`、孤儿三件套 `ChatHistory` 实体+Mapper+XML 与 `NovelKbChunks/NovelKbDocuments` 实体（全仓只有自引用），共 7 个文件 625 行；未用依赖 `spring-ai-pdf-document-reader`（全仓走 Tika）、`testcontainers:kafka`（唯一 IT 只用 Postgres）、`mybatis-spring-boot-starter-test`（零个 `@MybatisTest`）、`hutool-all`（仅 4 处调用，换 Spring `BeanUtils`/`UUID` 即可删），`jaxb-*` 随第 17 条升级一起删。
- **重复的小件**：`Bookshelf.vue:32` 手搓 `JSON.parse(localStorage)`，同文件 `:80` 已有带校验的工具；9 个页面把路由参数一次性读成常量（现在无应用内同路由换参跳转，暂不可达，给 `RouterView` 加 `:key="route.path"` 做一行保险即可）。

## 架构与耦合总评（非缺陷清单）

- **没有过度设计到需要推倒的地基**：单数据源、流水线状态机、整书的 CAS claim+租约+`FOR UPDATE SKIP LOCKED` Outbox、结算的行锁+CAS，都是匹配问题规模的正经写法，且有测试托底。真正的结构问题是上面第 4/8/9 条那种「失败路径语义错误」，不是分层问题。
- **耦合热点**：`BookInfoServiceImpl`（906 行）同时管展示、发布、榜单、搜索、导出、阅读计数，是全仓改一处怕三处的头号文件；`RagAdvisorFactory` 是所有检索的咽喉，第 7 条的优化一处生效全链路。
- **错误处理总体合格**：全局异常处理把未知异常、唯一键冲突、解析错误都脱敏（`ExceptionHandler.java:29-55`），安全头、CORS 白名单、actuator 只开 health/info 都到位；扣分项集中在「后台路径把失败吞成成功/ack」这类异步语义（第 3、4、13 条）和第 16 条的无效校验。
- **日志已成体系**（统一 traceId pattern），但上面几处 fail-open 目前只有 warn 日志没有告警信号，Redis/LLM 抖动时会无声降级持续不被发现——建议给第 2/3/4 条的失败路径各加一个计数指标再告警，而不是加新框架。

## 已核对过、确认没问题的（避免误伤）

- 鉴权拦截器白名单窄而准、Bearer 前缀强制、ThreadLocal 清理、`OPTIONS` 放行无对应全方法 handler 可打（`AuthInterceptor.java:35-77`、`WebMvcConfig.java:51-81`）；文档端点仅非 prod 免鉴权。
- 归属校验覆盖全：`BookOwnershipService.java:27-56` 在 pipeline/wiki/KB/成本/人审/规则/整书各 Controller 落地；未发布书详情对非作者 404。
- refresh 轮换是原子的 `GETDEL`、BCrypt 成本 12、数字密码被 `StrictStringDeserializer` 挡住。
- 用户自配 Key 的实现是范例级的：AES-256-GCM 随机 nonce、返回值只给掩码、SSRF 校验器逐个解析 IP 并在运行时复验、测试连接不回显密钥并按用户串行（`UserModelCrypto.java:61-72`、`UserModelConfigValidator.java:53-147`、`UserModelResolver.java:67`、`UserModelConfigService.java:241-245,318-324`）。唯一提醒：它是否启用取决于环境变量密钥是否配置（留空=禁用，应用照常启动，见 `application.yml:116`）。
- SQL 层零 `${}` 拼接；`.last("LIMIT "+n)` 只用钳制过的整数；向量过滤串只由 `Long` 拼成（`EmbeddingIndexService.java:161-184`）。
- 前端：无 `v-html`/`innerHTML`/`eval`；20 条路由全懒加载；定时器/监听器清理齐全；`http.ts` 的 single-flight 刷新+Web Locks+单次重放、SSE 空闲超时都写得对。
- 整书 claim/lease：CAS+代次+120s 租约全程守卫，worker 完成前 `watch.check()`，只吞 `BookLeaseLost`（`CreationTaskMapper.xml:79-148`、`BookChapterWorker.java:65-93`）。Knows 边界、规则引擎、双模型评审等核心域逻辑有测试托底。

---

Verdict: 地基是健康的（鉴权、归属、SQL、整书并发控制都经得起看），先修第 1 条默认密钥和第 3/4 条「假成功/吞失败」的异步语义——这三条决定了它现在能不能安全上线、后台失败了能不能自己好起来。其余按 P1→P2 顺序处理，P3 纯属减债。

Lean: -800 lines, -10 dependencies possible. （死文件已逐个全仓 grep 验证：后端 7 文件 625 行 + 前端 2 个生成声明文件 84 行 + 死包装函数约 100 行；依赖：前端 4 个完全未用，后端 PDF Reader、Testcontainers-Kafka、MyBatis-Test Starter 可直接删，Hutool 换 4 处调用后删，`jaxb-*` 随 jjwt 升级删。）

Not checked: 没有运行任何测试套件或真实负载（所有结论是静态阅读加调用链追踪；性能条目给的是复杂度证据，不是压测数据）；整体的 MinIO 桶策略、Postgres/Redis/Kafka 的网络暴露面、prod 有没有覆盖默认密钥，无法从代码确认，标了待验证；`site/` 静态页、SQL 脚本细节（只看了上面引用的两处）、真实模型冒烟未查；前端组件内部逻辑只抽查了本报告点名的文件，未逐个读 147 个文件。子审计亦未深入非管道类 CRUD 的每条路径。

*生成方式：三路独立审计（安全、性能/规模、前端/测试/瘦身）合并去重，关键条目由主审再逐行复核。本文只新增本报告文件，未修改任何业务代码或配置。*

---

## 附录：实测记录（2026-12-14 补跑）

### 测试套件（实际执行，证据见下方数字）

| 套件 | 命令 | 结果 |
|---|---|---|
| 后端 | `mvn test`（`lingmo-server/`） | **Tests run: 1434, Failures: 0, Errors: 0, Skipped: 3，BUILD SUCCESS，1m07s** |
| 前端类型 | `npm run type-check` | 通过（exit 0，无输出错误） |
| 前端单测 | `npm run test:unit -- --run` | **93 文件 / 581 测试全过，36.49s** |
| 前端构建 | `npm run build` | 成功（7.04s）；最大 chunk 为 `CreatorView` 457.80KB（gzip 147.53KB），其余页面 ≤106KB |

注：本机当前 shell 的 PATH 里没有 `mvn`，后端用的是 `~/.m2/wrapper` 里现成的 Maven 3.9.16；3 个 Skipped 是既有的真实模型冒烟测试默认跳过。结论：报告第 14 条说的「没有 CI」仍然成立——套件本身全绿，但没有任何自动门禁保证它持续全绿。

### 压测方法（两轮，条件一致便于对比）

- 工具：Python `urllib` + 线程池，每请求新建连接；并发 1/10/50，每接口每档 200/300/300 请求，先预热。
- 接口（全部公开只读，不写库、不调 AI）：`GET /api/book/category/list`、`GET /api/book/ranking?limit=20`、`POST /api/book/page {"pageNum":1,"pageSize":24}`、`GET /api/actuator/health`；第一轮经 `http://localhost:5173`（Vite 代理 `/api` → 8088，同时测了 5173 的静态壳 `/`），第二轮直打 `http://localhost:8088`。
- 每轮共 4 个真实接口、3200 请求。

### 压测结果对比

| 路径 | 并发 | RPS 区间（4 接口） | p95 延迟区间 | 错误 |
|---|---|---|---|---|
| 经 5173（Vite 代理） | 1 | 91–108 | 27–29ms（p50 4–5ms） | 0 |
| 经 5173 | 10 | 815–1316 | 10–25ms | 0 |
| 经 5173 | 50 | 854–1345 | 42–69ms | 0 |
| 直打 8088 | 1 | 112–198 | 21–27ms（p50 2–4ms） | 0 |
| 直打 8088 | 10 | 1505–2186 | 5–9ms | 0 |
| 直打 8088 | 50 | 1986–2366 | 19–28ms | 0 |

读法：

1. **后端本身在此负载下健康**：直打时并发 50 仍有约 2000+ RPS、p95 约 20–28ms、零错误；单请求 p50 个位数毫秒。
2. **Vite 开发代理是大头损耗**：同样的请求经 5173，吞吐约减半、p95 约翻倍（并发 50 时达 42–69ms）。这不是生产形态的证据——生产是静态构建文件直出，不走 Vite 代理；但它解释了本地开发时「接口忽快忽慢」的一部分原因。
3. **封顶仍不能全算到后端**：客户端、代理、后端同机回环，Python 端每请求新建连接本身也有上限；直打约 2400 RPS 的平台位可能是三者中最弱一环。返回体只有约 600B 且很可能命中缓存。
4. **没测的部分**：登录态接口、写接口、AI 流水线（会改真实库计数、消耗模型 token，故意排除）；报告第 11 条 `pageSize=-1` 的实际放大效果未在真实库上复现（代码证据已足够，复现需改库数据）；整书链路默认关，未压。
5. **一个实测到的坑（与报告无关的插曲）**：第一遍直测时地址拼成了 `http://localhost:8088/api` 再叠 `/api/...`，得到 `/api/api/...`，全部被拦截器以 HTTP 200 + `code:40100 未登录` 信封返回——看起来「全 200 零错误」其实全是鉴权拒绝。教训：看压测结果要核响应体大小/业务码，不能只看 HTTP 状态码。这也再次印证 `AGENTS.md` 里 context-path 与双 `/api` 的陷阱说明是对的。

压测脚本在仓库外（`%TEMP%/opencode/loadtest.py`），未入库；压测期间未修改代码、未写业务数据，其后工作区除本报告外无变更。
