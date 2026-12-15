# 上下文工程（第二期）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 11 处手写 prompt 拼接收敛为分层装配流水线（L0–L3 Section/Profile + token 估算预算 + manifest 审计落盘），P1 逐字不变先行，P2 统一双路径预算并目录化正典页，P3 语义压缩与缓存度量留在开关后。

**Architecture:** 新建 `agent/context` 内核（纯函数：Section 列表 → AssembledPrompt + Manifest）。各 Agent 旧构造器不变（装配器=null 走旧 `build*Prompt` 逐字路径），新构造器注入 `PromptAssembler` 并标 `@Autowired`（部署开关 `novel.pipeline.context-assembler.enabled` 默认 false）；P1 装配器保留声明顺序、不裁剪，仅计量，靠 golden 逐字测试证明两模式输出全等。Manifest 经 Context 对象 transient 字段回传、由持有 taskId 的 pipeline 调用点以 `StageCode.CONTEXT` 落 `creation_stage_artifact`（无 DDL，旁路静默）。

**Tech Stack:** Java 17 / Spring Boot 3 / Spring AI ChatClient / JUnit 5 + Mockito / Maven 3.9.16（`~/.m2/wrapper`，PATH 无 mvn）。开关与一期 `partial-resume` 独立。
**Spec:** `docs/superpowers/specs/2026-12-15-context-engineering-phase2-design.md`（上位提案 `2026-12-14-context-engineering-design.md`；基线盘点结论见 phase2 设计 §2）

## Global Constraints

- 开关 `novel.pipeline.context-assembler.enabled` 默认 `false`；关 = 旧拼接逐字路径（旧构造器/旧 `build*Prompt` 不删、不改文案）。
- P1 装配器**不重排、不裁剪**（预算只计量）；顺序调整与裁剪启用是 P2 的显式变更，每次须更新 golden 并在汇报中标注。
- 可见性矩阵不变（提案 §2.3）：Writer prompt 永不含伏笔排期/回收信息；永不压缩项（锁定约束、硬事实、目标字数与视角、安全规则、章卡目标与转折）见提案 §3.3。
- Manifest 无新表：`creation_stage_artifact` + `StageCode.CONTEXT`，`inputFingerprint=systemHash`；保存失败静默，绝不阻断生成（旁路语义）。
- Hash 口径：`PromptManifest.hashOf(text)` = SHA-256 十六进制（UTF-8）；`promptVersion` 常量 `v2-p1`，任何文案/顺序变更必须升版本。
- 不改生成拓扑、安全门、`ChapterBudget` 语义（执行预算与上下文字符预算是两件事，不合并）。
- 代码类与方法加必要简单注释（用户要求）；每阶段测试全绿 + 内置浏览器冒烟通过后才进下一阶段；不自动 commit（AGENTS.md），等用户确认。
- 回归基线：`cd lingmo-server && mvn test` 全绿（当前 1508 tests / 3 skipped）。

## Review Focus

1. **逐字parity回归**：装配模式下 Critic 规则块、Writer 续写块（「断点续写，不得重复」）、数据边界声明被改字/吞空白 → Task 3/4 golden 全等测试（同一 Context，旧法 vs 装配法 system/user 全等）。
2. **可见性泄漏**：Writer 装配混入 `renderPlannerThreads` 排期段 → Task 4 断言 Writer system+user 不含排期字段（沿用既有线程渲染口径区分）。
3. **Manifest 拖垮主链路**：落盘抛错冒泡到生成 → Task 5 用抛错 stub 断言生成结果正常、仅 WARN。
4. **关记忆连贯性**：装配开时 Writer 不挂记忆，FAST 同章二次请求靠显式上下文 → Task 5 golden 对比（同输入两次调用 user 文本一致）+ 全量回归；质量人工抽检留 P3 验收。
5. **Spring 装配歧义**：Agent 多构造器导致启动失败 → 新构造器标 `@Autowired`，`mvn test` 无 `@SpringBootTest` 无法覆盖启动，需在 Task 5 用 `mvn -DskipTests package` + 人工启动冒烟确认（浏览器测试时一并验证后端可启动时执行）。
6. **P2 裁剪误杀**：预算启用后 REQUIRED/永不压缩项被裁 → 每个 P2 裁剪任务带「永不压缩项完整」断言。

---

## P1 可观测与统一装配（逐字不变）

### Task 1: 装配内核（ContextLayer/PromptSection/TokenEstimator/PromptBudget/PromptManifest/PromptAssembler）

**Files:**
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/ContextLayer.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/PromptSection.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/TokenEstimator.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/PromptBudget.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/PromptManifest.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/AssembledPrompt.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/context/PromptAssembler.java`
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/agent/context/PromptAssemblerTest.java`

**Interfaces:**
- Produces: `enum ContextLayer { L0_CONTRACT, L1_BOOK, L2_CHAPTER, L3_CALL }`；`enum PromptSection.Role { REQUIRED, OPTIONAL, COMPRESSIBLE }`、`enum PromptSection.Target { SYSTEM, USER }`；`record PromptSection(String id, ContextLayer layer, Target target, Role role, int priority, String text)`；`TokenEstimator.estimateTokens(String)` = `ceil(text.length() * 0.9)`（null/空→0）；`record PromptBudget(int l0Max, int l1Max, int l2Max, boolean trimEnabled)` + `PromptBudget.UNLIMITED`（三上限 MAX_VALUE、trimEnabled=false）；`record SectionStat(String id, String layer, String hash, int chars, int tokens, boolean trimmed, String trimKind)`；`record PromptManifest(String agent, String promptVersion, String systemHash, int inputTokensEst, List<SectionStat> sections)` + `static String hashOf(String)`（SHA-256 hex）；`record AssembledPrompt(String system, String user, PromptManifest manifest)`；`PromptAssembler.assemble(String agent, List<PromptSection> sections)` 与 `assemble(String agent, List<PromptSection> sections, PromptBudget budget)`——保持输入顺序，SYSTEM 段按序拼成 system、USER 段按序拼成 user（段文本自带其尾部空白，与旧拼接逐字衔接）；`promptVersion = "v2-p1"`。
- 裁剪语义（trimEnabled=true 时，内核内实现供 P2 用，P1 调用方传 UNLIMITED）：按层配额统计 tokens，超配额时先 DROP 最低 priority 的 OPTIONAL 段（`trimKind="drop"`），再对 COMPRESSIBLE 段截尾保留至配额内（`trimKind="tail"`，从尾部切、保尾部文本）；REQUIRED 永不裁。

- [ ] **Step 1: 写失败测试**——顺序与分流（system/user 按 Target 分开、顺序保持、manifest sections 的 hash/chars/tokens 正确）；UNLIMITED 不裁；trimEnabled=true 时 OPTIONAL 低优先级先 drop、COMPRESSIBLE 截尾、REQUIRED 保留；TokenEstimator 边界（null=0、10 字=9）。
- [ ] **Step 2: 跑测试确认失败**（`mvn test -Dtest=PromptAssemblerTest`，编译失败）。
- [ ] **Step 3: 实现**六个类（简单注释），裁剪逻辑按接口块。
- [ ] **Step 4: 跑测试确认通过**。
- [ ] **Step 5: 汇报变更，等待用户确认提交**（不自动 commit）。

### Task 2: WriterContext 挂载点 + WriterAgent 装配接入（逐字 parity）

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pojo/pipeline/WriterContext.java`（加 transient `promptManifest` 字段 + getter/setter）
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/agent/WriterAgent.java`（新构造器委托模式；`buildSystemPrompt/buildUserPrompt/buildRewritePrompt` 装配分支；section 切分与旧拼接逐字对应：世界观/人物/摘要/伏笔/风格各一段 L1+SYSTEM，硬约束+数据边界一段 L0+SYSTEM，creationType 任务句一段 L3+SYSTEM（保持旧位置与尾部空白），书名行归 world 段首；大纲段 L2+USER、用户输入 L3+USER；重写段：大纲 L2+USER、原稿 L3+USER、问题清单 L3+USER；续写说明 L3+USER）
- Test: Create `lingmo-server/src/test/java/com/linpj/novel/create/agent/WriterPromptAssemblyTest.java`

**Interfaces:**
- Consumes: Task 1 内核。
- Produces: `WriterAgent(LlmGateway, MessageWindowChatMemory, RagAdvisorFactory, Duration, PromptAssembler)` 新构造器（标 `@Autowired`，Spring 用此构造；`assembler` 可为 null→旧路径）；compose 类方法在装配分支把 `AssembledPrompt.manifest()` 写回 `context.setPromptManifest(...)`。旧三构造器保留（委托 assembler=null）。
- Spring 开关：`PromptAssembler` 由 `CreationPipelineService`/Spring 装配——本任务只定构造器签名，Bean 装配在 Task 5（`@ConditionalOnProperty` 或在 WriterAgent 构造器内按开关决定是否使用注入的 assembler，为避免多 Bean 条件复杂度：assembler Bean 常驻，开关判断放 Agent 字段 `assemblerEnabled` 由构造器参数 boolean 决定——实施时二选一并记 Ruling）。

- [ ] **Step 1: 写失败测试**——stub ChatModel 捕获 Prompt（照 `WriterAgentResumeTest` 既有写法）：同一全字段 WriterContext（世界观/人物/摘要/伏笔/风格/大纲两场景/creationType），legacy 模式与 assembler 模式捕获的 system+user 全等；assembler 模式后 `context.getPromptManifest()` 非空且含 `book.world` 等 section id；重写与续写两变体同样全等。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**（section 切分逐字对齐旧 StringBuilder 拼接结果是本任务全部难点）。
- [ ] **Step 4: 跑测试确认通过**（含 `WriterAgentResumeTest`、`UserModelRoutingAgentsTest` 不回归）。

### Task 3: Critic + Planner 装配接入（共享事实块收敛）

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pojo/pipeline/CriticContext.java`、`PlannerContext.java`（transient `promptManifest` 字段）
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/agent/CriticAgent.java`（新构造器 + `@Autowired`；`buildUserPrompt` 与 `buildFactualBase` 共用 `factualSections(...)`；规则块单 L0 段；compare/verifyPolish 本期不接 manifest，装配只覆盖 `review` 主路径）
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/agent/PlannerAgent.java`（新构造器；五字段段与 Writer 同渲染、分段 id 用 `book.characters` 等共用 id 以便 manifest 横向对比）
- Test: Create `lingmo-server/src/test/java/com/linpj/novel/create/agent/CriticPlannerAssemblyTest.java`；既有 `CriticPromptConsistencyTest` 须保持全绿

**Interfaces:**
- Consumes: Task 1/2 的内核与构造器模式。
- Produces: Critic/Planner 的 assembler 分支与 manifest 回填（Critic 以 draft 段 L3+USER 开头保持旧序）；`CriticAgent.reviewRulePrompt()` 静态文本不动（契约测试逐字锁定）。

- [ ] **Step 1: 写失败测试**——Critic review 与 Planner plan 的 legacy vs assembler 全等捕获；manifest 非空。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**。
- [ ] **Step 4: 跑测试确认通过**（含 `CriticPromptConsistencyTest`、`CriticL2GatewayTest`）。

### Task 4: Manifest 落盘 + Writer 记忆随装配开关关

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pojo/pipeline/StageCode.java`（加 `CONTEXT`）
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/StageArtifactStore.java`（加 `saveManifest(long taskId, String agent, int round, PromptManifest manifest)`，内容 Map：agent/promptVersion/systemHash/inputTokensEst/sections[{id,layer,hash,chars,tokens,trimmed,trimKind}]；失败静默）
- Modify call points（调用后读 context manifest 非空才存）：`pipeline/WriterCriticLoop.java`（writeFirstDraft 返回后以 round=1、rewriteLoop 每轮以 round+1、Critic 首审后 round=1 与重写复审 round+1——经 `reviewDraft` 内的 CriticContext 回填读取）、`pipeline/PlanningStage.java`（Planner 后 round=1）、`pipeline/CandidateRoundRunner.java`（写作/续写后 round、评审后 round）
- Modify: `agent/WriterAgent.java`（assemblerEnabled 时三处建客户端不挂 `MessageChatMemoryAdvisor`）
- Test: Create `lingmo-server/src/test/java/com/linpj/novel/create/pipeline/PromptManifestPersistenceTest.java`；Modify `WriterPromptAssemblyTest`（记忆关断言）

**Interfaces:**
- Consumes: Task 2/3 的 manifest 回填。
- Produces: `StageArtifactStore.saveManifest(...)`；调用点统一模式「Agent 调用返回后，context.getPromptManifest()!=null → saveManifest(taskId, agentKind, round, manifest)」（agentKind 字符串：`writer`/`critic`/`planner`）。

- [ ] **Step 1: 写失败测试**——saveManifest 写 artifact（mock mapper 捕获参数：stage=CONTEXT、inputFingerprint=systemHash）；mapper 抛错时 saveManifest 不抛；装配开时写两轮同章，mock memory 的 `get` 从未被 advisor 调用（关记忆），旧模式仍调用。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**。
- [ ] **Step 4: 跑测试确认通过** + 装配器 Bean/开关装配（`novel.pipeline.context-assembler.enabled` 默认 false，未配置时与现状一致；grep 确认 yml 无覆盖）。

### Task 5: P1 全量回归 + 浏览器冒烟

- [ ] **Step 1**: `mvn test` 全量绿（≥1508）；开关关/开两模式下相关测试套件（Writer/Critic/Planner/记忆）均绿。
- [ ] **Step 2**: 起后端 + 前端，内置浏览器打开工作台与整书面板截图留证（顺带验证 Spring 多构造器装配可启动）。
- [ ] **Step 3**: 汇报 P1 变更清单与 parity 证据；P2 细化任务（见下）经确认后进入。

---

## P2 统一预算与双路径（进入前细化，本节为锁定范围）

### Task 6: 装配器预算启用 + ContextAssemblyService 口径统一
- `PromptBudget` 配额（L0 800/L1 3500/L2 3000 token 估算）经 `novel.pipeline.context.*` 配置注入；`ContextAssemblyService.trimToBudget` 改为按 section 优先级回调装配器裁剪，计量纳入 outline 与 system 段；保留既有契约测试口径（8000 字符级断言同步改 token 口径并标注）。测试：超长世界观不超 L1 配额、永不压缩项完整（锁定约束/目标字数/硬事实）。

### Task 7: 整书路径接入同一预算 + 角色简报补人设
- `BookCreationContextService` 冻结期 `characterPrompt` 改为角色卡投影（姓名/性格/背景/目标/生死/位置/物品），无位置角色保留并渲染「位置：未定」；`BookCreationSnapshot.writer()/critic()/plannerContext()` 产出字段后走与工作台相同的 section 预算（在 Agent 装配前对 Context 字段做预算裁剪回调）。测试：`BookCreationSnapshotTest` 既有断言同步（frozenEvidence 逐字相等保持）、人设字段出现、无位置角色不被丢。

### Task 8: 正典目录化（独立开关）
- `PipelineFeatures.wikiCatalog`（默认 false）：工作台 wiki 页块渲染为目录 section（标题 + 一行摘要 + `[wiki:id]`），全文靠既有 RAG 路由按需取；开关关走现行整块渲染逐字路径。测试：目录模式下世界观段不含页全文、含目录行与 id；可见性（Critic 同目录口径）。

### Task 9: L2 三 Gateway + Polisher 接入
- Writer/Critic/Planner L2 Gateway 的 `taskPrompt/systemPrompt` 改走装配器（工具说明段归 L0、取证指令归 L3），manifest 经各自调用点回填；Polisher 扩可空 context 参数接入（缺位旧签名），verifyPolish 双全文维持现状口径。测试：三 Gateway 既有捕获断言（nodeId/工具白名单/`proposal.emit`）保持、parity 全等。

## P3 语义压缩与缓存度量（机制先行，默认关）

### Task 10: 压缩开关与缓存度量字段
- 生成式压缩仅在 L1/L2 硬顶时触发（独立开关默认关，结果在 manifest 标记 `trimKind="summarize"`）；manifest 增 `cacheHitTokensEst`（systemHash 前缀长度估算口径，provider 透出后再接真实值）。质量验收需真跑抽检，本任务只落机制与开关，不翻默认。

### Task 11: P3 验收采样
- 真实模型小样本真跑：单章 input token、总耗时、Critic 通过率、规则违规率对比基线；结论写证据文件后决定默认策略。无真跑环境时只交付机制并明示未验收。

---

## Self-Review 记录

- Spec 覆盖：提案 §1 分层→Task 1；§2 可见性→全局约束 + Task 3/7 测试；§3 预算与压缩→Task 1（内核裁剪）/6/8/10；§4 manifest→Task 4（以 artifact CONTEXT 取代新表，提案 §4.4 亦允许此取舍）；§5 排序与关记忆→Task 2（声明序策略）/4；§6 工程化→Task 1–4（单一入口分阶段、golden、开关）；§7 落地顺序 P1→Task 1–5、P2→Task 6–9、P3→Task 10–11。
- 类型一致性：`PromptSection/PromptBudget/PromptManifest/AssembledPrompt` 定义于 Task 1，Task 2/3/4 同签名消费；`saveManifest` 签名 Task 4 定义、调用点 Task 4 同任务落齐。
- 已知留白（实施时决断，不改外部契约）：开关判断放 Agent 字段还是 Assembler 内部（Task 2 二选一记 Ruling）；golden 快照用内联期望还是测试资源文件；manifest round 口径已给建议值（Task 4）。
- 与一期衔接：续写前缀在装配器中为 L3 段（`continueDraft` 的续写说明段），一期契约测试（`WriterAgentResumeTest`）必须在装配开/关双模式下保持绿。
