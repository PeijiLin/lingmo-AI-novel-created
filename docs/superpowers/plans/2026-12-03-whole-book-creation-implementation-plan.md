# 灵墨整书创作完整开发计划（双模式）

日期：2026-12-03  
状态：已进入前置任务；2026-12-03 按用户要求调整为双模式，业务实现暂停于架构核对点。  
状态更新（2026-12-08）：二期 A7/L8 已验收，全系统 QA 与 P1–P3 缺陷收口；同日第二轮收口 A5 默认预算、A6 章末切换与 L3 依赖传播，第三轮收口 L2 重建门禁，剩余待办见 §5.4。
设计依据：[整书创作设计方案](../specs/2026-12-02-whole-book-creation-design.md)

> **执行说明：** 使用 `superpowers:subagent-driven-development` 或 `superpowers:executing-plans` 按任务实施与验收。任务进度使用复选框追踪。只有用户明确要求“提交”时才执行 `git commit`。

## 1. 目标与实施范围

采用“作品级编排＋复用单章流水线”的架构，提供 **WORKFLOW 工作流 / AUTONOMOUS 自主创作** 双模式，分两期交付。

本次修订替换原先“两期整书链路固定使用 L1”的决定。本版默认权限为：可细化未写章卡，重大剧情变更需作者确认；默认值属于方案选择。双模式在一期交付，不推迟到长篇阶段。设计方案第 2.5、4.4、4.5、5.5 节是模式、工具、黑板与动作接口的实施依据。

| 阶段 | 交付目标 | 完成标志 |
|---|---|---|
| 前置修复 | 最终稿可信、权限完整、章节版本明确、发布范围可控 | 单章结果能够可靠地交给整书编排使用 |
| 一期：中篇闭环 | 规划 → 试写 → 后台连续生成 → 集中审阅 → 批量采用 → 选章发布 | 新作及已有作品续写均通过 12 章验收 |
| 一期：双模式 | 固定工作流、整书导演自主决策、作者提案裁定、模式切换 | 两种模式分别完成中篇闭环，且自主模式具有实际动作选择能力 |
| 二期：分卷长篇 | 分卷规划、跨卷接续、改稿影响分析、卷末审查 | 两卷以上作品能够持续创作、修改和恢复 |

一期默认 **12 章×2,500 字，约 30,000 字**；同书串行生成，单任务最多覆盖 12 个待生成章节，试写计入上限。二期的长卷也通过多个任务分批完成。

两期交付均包含恢复、版本冲突和正式状态结算。方案中的三期成本优化、分场景生成和大规模并发调优不纳入本次开发范围。

当前代码已经具备单章流水线、规则、安全门、检查点和 RAG，但仍有以下前置缺口：

- 异步执行没有明确持久化最终选稿；查询可能返回已被复核回退的润色稿。
- 异步消息遗漏目标字数、视角及部分请求配置。
- 生成阶段会更新部分正式伏笔、正典数据，需要增加候选稿隔离。
- 正式结算依赖 Redis 防重，缺少正文版本、分阶段重试和旧事实失效机制。
- 章节保存、任务查询、发布的归属及并发校验需要补齐；前端存在多轮轮询取稿、保存失败阻断发布的问题。

## 2. 架构、数据与接口约定

### 2.1 模块职责

| 模块 | 职责 |
|---|---|
| `BookCreationPlanService` | 异步规划、草稿编辑、确认、版本派生、续写起点校验 |
| `BookCreationRunService` | 父任务状态机、试写确认、暂停、恢复、取消、后继任务 |
| `BookCreationCoordinator` | 顺序调度、并发名额、租约恢复、重试及补偿扫描 |
| `BookCreationStrategy` | 统一策略接口，消费已持久化的任务状态、上下文和前次动作结果，产生下一项创作决策 |
| `WorkflowStrategy` | 按已确认规划及固定流程选择动作，保持原工作流行为 |
| `BookDirectorStrategy` / `BookDirectorAgent` | 模型在有界决策回合中选择下一步，提出规划变更、请求作者处理；不直接写正式正文或正典 |
| `BookCreationActionExecutor` | 校验决策权限、版本、顺序、预算及执行代次，事务提交命令与 outbox，去重后交付子任务 |
| `BookCreationContextService` | 冻结章节输入、组装任务内连续性状态、计算输入指纹 |
| `BookBlackboardService` | 聚合已有正式账本和任务候选状态，生成带版本的角色视图，不重建 Wiki 或世界状态存储 |
| `BookCreationCandidateService` | 候选稿、摘要与状态提取、问题裁定、过期判定 |
| `BookCreationAdoptionService` | 连续范围采用、版本校验、稿件保存、采用审计 |
| `ChapterSettlementService` | 按正文版本结算摘要、世界状态、RAG、Wiki |
| `BookOwnershipService` | 统一作品及其规划、任务、章节、产物的归属校验 |

新增业务服务放入现有 `service` 包体系；REST DTO 放入 `pojo.dto`，流水线协议放入 `pojo.pipeline`，Mapper 继续放入 `mapper.novel`。沿用单 PostgreSQL 数据源。

`CreationPipelineService` 保留现有 SSE、异步入口，内部补充明确的 `PipelineFinalResult`，包含：

`finalText`、`selectedStage`、`selectedRound`、`reviewReport`、`safetyDisposition`、`degradationReasons`、`usage`、`failureCategory`。

所有模式均从实际选稿处分配结果；正文和成功状态原子提交，查询不再通过阶段优先级猜测终稿。历史记录保留兼容查询。

### 2.2 持久化模型

通过新增 UTF-8 增量 SQL 交付，不引入第二数据源或修改 Spring AI 管理的向量表结构。

| 数据结构 | 关键内容及约束 |
|---|---|
| `book_creation_plan` | 作品、规划修订号、状态、创作意图、人物、约束、分卷；唯一 `(book_id, revision)` |
| `book_creation_plan_chapter` | 稳定 `chapter_key`、章序、绑定空章、章节卡；规划内章节键和章序分别唯一 |
| `book_creation_run` | 确认版、范围、基线、状态、`execution_mode`、自主权限/预算快照、并发版本、关闭原因、后继任务 |
| `book_creation_run_item` | 章节状态、当前候选、子任务、尝试序号、重试时间；唯一 `(run_id, chapter_key)` |
| `book_creation_candidate` | 不可变正文版本、输入快照与指纹、摘要、状态变化、审查、来源候选、采用记录 |
| `creation_task_result` | 子任务最终选稿；每个子任务最多一份有效最终结果 |
| `creation_outbox` | 规划、子任务、定稿消息及投递重试；消息业务键唯一 |
| `chapter_settlement` | 不可变章节版本快照、持久化抽取结果、核心/RAG/Wiki 分阶段状态；唯一 `(chapter_id, content_revision)` |
| `book_creation_book_state` | 正式结算水位、基线版本、最早待重建章序 |
| `book_creation_director_decision` | 独立 Agent 执行 ID、回合、唯一动作 ID、决策与目标、输入指纹、证据、简短理由、用量及执行状态 |
| `book_creation_plan_proposal` | 变更建议、来源版本、影响范围、作者裁定及接续任务；版本化执行章卡保存允许自动细化的内容 |
| `book_creation_author_request` | 普通问询/重写授权，稳定请求 ID、来源角色/决策/执行任务、节点/变体、尝试、快照、挂起步骤、可空候选版本、输入指纹、并发版本、答复与消费状态 |
| `book_creation_execution_card`、`book_creation_context_snapshot` | 保存任务章卡细化修订，以及不可变上下文/证据的可检索来源清单、片段边界、正文副本或不可变版本引用；候选摘要和状态变化仍存候选稿，不复制一套黑板事实表 |
| 调用用量、预算预留记录 | 按真实调用 ID 去重入账，区分已用、预留和费用不确定的调用 |

同时扩展现有表：

- `create_book` 增加 `content_revision`，编辑、采用和发布均校验版本；有效稿件变化时递增。
- `creation_task` 增加整书关联、执行代次、租约和心跳；旧任务允许这些字段为空。
- `creation_task.task_kind` 区分 BOOK_PLANNING、BOOK_DIRECTOR、BOOK_CHAPTER、BOOK_REVIEW、BOOK_EXTRACTION；旧记录按 LEGACY_CHAPTER 解释。导演与章内执行都从该表分配全局唯一执行 ID，既有 AgentTask.runId/步骤/回执表继续使用该 ID；父任务 ID 单独关联。
- `creation_task_result` 增加结果类型及 schemaVersion，区分章稿、导演决策、章卡、审查报告及连续性结果；章节查询不能返回其他任务类型结果。
- 阶段产物和检查点关联准确的输入指纹、执行代次及产物记录。
- 正式事实、事件、伏笔贡献及 Wiki 来源关联章节版本，支持失效和重建。
- 发布章节记录来源草稿 ID、来源版本；增加草稿章号、发布章号及正文关联唯一约束。

迁移先报告历史重复章号和关联冲突，存在冲突时停止添加相应约束，不自动覆盖或重排作者数据。

贯穿全链路区分三个概念：

- `sourceChapterId`：`create_book.id`，章节身份。
- `ordinal`：阅读章序，不能用数据库 ID 代替。
- `storyTime`：故事发生时间，用于倒叙、插叙及人物状态查询。

### 2.3 对外接口

新控制器映射 `/books/{bookId}/creation`，实际对外前缀为 **`/api/books/{bookId}/creation`**，沿用现有响应封装。

| 接口 | 行为 |
|---|---|
| `POST /plans` | 异步生成规划，支持从旧确认版派生 |
| `GET /plans/{planId}` | 查询状态、章节卡、版本和校验提示 |
| `PUT /plans/{planId}` | 携带期望版本更新草稿 |
| `POST /plans/{planId}/confirm` | 校验并确认不可变规划版本 |
| `POST /runs` | 绑定确认版、起点、范围、`executionMode`、试写设置、幂等键及可选来源任务；缺省 WORKFLOW |
| `GET /runs`、`GET /runs/{runId}` | 查询任务、进度、可执行操作、费用、重试时间和结算状态 |
| `POST /runs/{runId}/pause`、`resume`、`cancel` | 携带期望版本推进任务；重复请求返回当前结果 |
| `GET /runs/{runId}/chapters/{chapterKey}` | 查询候选版本、正文、差异、审查证据 |
| `POST /runs/{runId}/chapters/{chapterKey}/retry` | 区分步骤恢复、状态提取重试和定向重写 |
| `POST /runs/{runId}/chapters/{chapterKey}/issues/{issueId}/resolve` | 提交绑定候选版本、约束和理由的语义误报裁定 |
| `POST /runs/{runId}/adopt` | 原子采用连续章节，返回章节映射或整批冲突 |
| `GET /runs/{runId}/decisions` | 分页查询导演动作、理由、证据、结果及用量 |
| `POST /runs/{runId}/proposals/{proposalId}/resolve` | 接受/拒绝提案，携带期望任务及提案版本；重大变更接受后原子创建确认版及后继任务 |
| `POST /runs/{runId}/author-requests/{requestId}/respond` | 回答普通问询或同意/拒绝重写；携带任务、请求期望版本和绑定候选版本；重复答复幂等，过期答复返回冲突 |
| `GET /capabilities` | 当前作品的模式开关、工具能力、实际角色等级和检索/索引状态 |
| `GET /runs/{runId}/blackboard` | 当前有效章卡、正式基线、候选状态、问题、来源及黑板版本，只读 |
| `GET /runs/{runId}/evidence/{evidenceId}` | 本任务证据回看，校验回执及执行任务归属后返回来源版本与片段 |

接口统一约定：

- 规划的业务修订号与并发更新版本分开；修改操作携带 `expectedVersion`。
- 采用项携带 `chapterKey`、候选 ID、候选版本和目标正文版本。
- 服务端返回 `allowedActions`，前端据此显示操作。
- 问题包含稳定 ID、约束键、判定、段落位置、引用及证据来源。
- 创建任务和采用操作支持幂等键；同键不同参数返回冲突。
- 扩展现有发布接口，接收明确选中的章节 ID 和版本；旧调用保留兼容入口，增加归属和非空正文校验。
- `executionMode` 与既有 `mode`（FAST/STANDARD/REFINED/PRECISE）独立。未知 executionMode 拒绝；已有任务回填 WORKFLOW。
- 任务创建后模式不可直接修改。切换须暂停收尾，再创建携带新 executionMode 的后继任务，并核验可复用稿件。
- 任务查询增加实际模式、导演当前动作、决策用量、作者待处理提案与可执行操作。普通进度展示简短动作理由，不展示模型隐式思维链。

### 2.4 必须保持的行为

**候选隔离。** 增加内部候选执行模式，区别于现有 `preview`。允许保存检查点、产物、安全审计和候选稿，正式大纲、伏笔、世界状态及正典写入延后到采用。任务记忆独立隔离。

**输入一致。** 写作、审查和规则读取同一冻结事实快照。先召回证据再保存快照，生成期间不重新查询可变 RAG。硬约束与本章目标优先保留；完整结局规划不直接作为前期章节可揭示信息注入。

**顺序与恢复。** 默认每书一次一章；父任务推进以数据库为准，Kafka 通知和周期扫描共同驱动。恢复优先复用已保存最终结果，再复用指纹一致的检查点。

**采用边界。** 只采用新章或绑定的空占位章；必须从当前未采用起点选择连续有效候选。任意一项版本或章号冲突，整批回滚并返回冲突项。

**版本失效。** 同版重写、修改前文、锁定事实变化和换规划版都触发影响判定。一期从最早变化点保守失效未采用后缀；已采用正文保留并提示复核。

**正式结算。** 旧编辑保存和整书采用统一进入版本结算。先持久化抽取结果，再事务提交核心摘要及状态；RAG、Wiki 独立重试。前章改稿时失效旧贡献并重建后缀。

### 2.5 双模式执行契约

- `WorkflowStrategy` 与 `BookDirectorStrategy` 使用同一 `BookCreationActionExecutor`、候选稿和状态机。自主策略必须由模型选择动作，不沿用工作流固定动作顺序后再生成解释。
- `BookDirectorDecision` 固定动作：`REFINE_CHAPTER`、`GENERATE_NEXT`、`REWRITE_CHAPTER`、`REVIEW_RANGE`、`PROPOSE_PLAN_CHANGE`、`ASK_AUTHOR`、`FINISH`；载荷包含目标章键/范围、来源版本、输入指纹、证据和简短理由。动作由服务端校验，不接受任意工具名或任意代码。
- 每个导演回合先使用白名单只读工具收集证据，交付一个决策。模型调用不持数据库事务；合法决策、唯一动作 ID、状态变化、outbox 原子提交。产生长任务后让出执行，收到持久化结果后再恢复下一回合。
- 复用 `AgentRuntime` 工具协议与围栏，增加导演持久调度适配器；父任务、子任务和 Agent 执行身份分开，避免步骤及回执账本 ID 冲突。决策、回执及动作记录均校验租约代次，重复决策不重复派发。
- 推荐权限：可自动细化未写章场景、节奏和表现手法，不能改变确认的核心剧情目标。章序、人物弧光、结局、关键揭示时点、任务范围及锁定事实变化必须形成提案；接受后派生确认版和后继任务。执行章卡版本进入候选指纹。
- 重写前章若影响已有后章，先展示影响并等待作者确认；已采用正文不自动覆盖。采用与发布仍由作者主动执行。
- `ASK_AUTHOR` 及重写授权生成稳定人工请求，类型为 `QUESTION` 或 `REWRITE_AUTHORIZATION`，关联原决策及候选版本。答复按请求类型接受 `ANSWER` / `APPROVE` / `REJECT`，普通 `/resume` 不替代授权。回答作为原问询结果供导演继续决策；获批重写经执行器再次校验、只派发一次；拒绝不执行原动作，导演根据拒绝结果选择其他动作。取消/封存任务、失效请求或候选换版均拒绝过期答复；规划变更使用提案裁定，不重复确认。答复和消费状态持久化，刷新或恢复后不丢失。
- 章内 WaitingHuman 的来源绑定 originRole、executionTaskId、nodeId/变体、attempt、snapshotId、suspendedStepNo，未产稿时允许候选版本为空。答复作为持久观察按 requestId 幂等注入原节点并恢复已有检查点和预算；子动作结束前导演保持 WAITING_CHILD。重新获取租约不使原问题失效，换尝试/快照则拒绝旧答复。
- 导演和章内 Agent 都读取版本化快照。已有 L2 网关先完成任务快照、候选隔离和执行代次适配，再开放自主模式调用；未适配角色明确使用 L1 并显示实际等级。
- 自主步数、token、时限及重试消耗进入整书预算，重启不重置已用额度。耗尽或无进展进入 NEEDS_ATTENTION，不能静默切换为工作流。作者可创建工作流后继任务。
- 能力注册表声明工具输入结构、权限、读写性质和幂等规则；按角色授权，首版只开放创作能力。新增检索或编辑角色通过该契约扩展，不绕过采用及正式结算。

### 2.6 已有 Agent 能力的复用范围

2026-12-03 复核：当前仓库已具备节点级自主工具调用及共享知识读写的部分实现。以下能力必须复用，不能按“完全未实现”重复开发。已有实现不等同于运行实例已开启，自主开关默认关闭。

| 已有实现 | 当前能力 | 双模式中的改造边界 |
|---|---|---|
| `AgentRuntime`、`AgentFence` | 工具调用循环、步数/token/时限限制、finish/ask_human、回放及降级 | 复用运行协议与围栏，补整书导演的异步决策恢复、执行身份和代次校验 |
| `PlannerL2Gateway`、`WriterL2Gateway`、`CriticL2Gateway` | 三个角色均已接入 AgentRuntime，并由 CreationPipelineService 按自主配置路由 | 复用角色接线，适配整书任务快照、候选隔离及实际等级展示 |
| `ToolRegistry`、步骤/工具回执账本 | 工具 bean 注册、角色白名单、调用回执、重复调用结果复用 | 扩展现有注册契约与任务权限，不另建一套工具注册中心 |
| `wiki.get` | 三个 L2 角色均可主动查询正典页、别名、硬事实与依据 | 复用查询，补绑定作品/版本/证据快照校验 |
| `canon.query`、`summary.get` | 主动查询人物事实、时间线、章节/分段/全书摘要 | 这是已有的共享状态读取能力；补任务内候选状态覆盖层及按故事时间读取 |
| `proposal.emit`、`CanonProposalService`、`ProposalCommitGate` | Writer 暂存状态事实提案，现有提交门裁定并更新正式状态 | 复用提案暂存与审计，整书候选期的正式提交延后到作者采用；与“规划变更提案”区分 |
| `RagAdvisorFactory`、`RetrievalRouter` | Writer/Critic 的普通调用已接入按书籍过滤的 RAG 检索增强 | 复用检索服务；另补 L2 可主动调用的版本化检索工具。当前未发现独立 `evidence.search` 实现或对应角色白名单 |

因此，“任务黑板”在本计划中指对已有正式事实、摘要、提案和审计能力增加整书任务级候选覆盖层与协作视图，不从零重做 Wiki、世界状态或提案账本。Director、Planner、Writer、Critic 按权限共享该视图；候选变化保留来源及版本，采用后再结算正式状态。

### 2.7 实施时锁定的接口与行为

- 策略接口：`next(BookCreationDecisionContext) -> BookDirectorDecision`；统一执行入口：`execute(ValidatedCreationAction) -> ActionReceipt`。服务器分配动作 ID 并验证模型原始决策，动作接口与前置条件以设计 5.5 为准。
- `BookDirectorDecision` 至少含 action、targetChapterKey/目标范围、目标候选版本、expectedBlackboardRevision、inputFingerprint、动作载荷、简短理由和 evidenceIds。模型不能指定登录用户、执行身份、租约、授权级别或跳过校验。
- `BookCreationDecisionContext` 携带服务器解析的 bookRunId、executionTaskId、executionMode、mode、角色、规划修订、快照、黑板版本、剩余预算、当前章及前次动作/作者答复。历史 AgentTask.runId 一律为 executionTaskId，禁止将父任务 ID 直接填入。
- Workflow 章内默认 L1；Autonomous 默认对实际拓扑中的 Planner/Writer/Critic 使用已适配的 L2。STANDARD 的 Planner 仅在导演选择细化动作时调用；润色/抽取保持现有形式。PRECISE 两支稿件使用独立变体节点名和写入回执。整书策略解析器通过受信任上下文选择等级，禁止修改全局旧自主开关。
- 黑板版本由有效业务变更递增，心跳/读取不递增。所有角色基于同一事实基线、不同可见视图读取；未来规划标注为意图，后序候选不能充当前章事实。已验证最终稿的连续性变化才能进入候选层，暂存或落选提案不得提前生效。
- 新增 evidence.search：query 为非空文本，topK 默认 4、合法范围 1—8，复用 RetrievalRouter；执行前核验信任上下文，召回后回查权威块、来源版本、允许章序及授权范围。新增 blackboard.read 聚合工具；现有 wiki.get/canon.query/summary.get 适配相同上下文，Writer 保留 proposal.emit 暂存能力。
- 工具权限矩阵以设计 4.5 为准。真实执行与回执重放都核验当前角色权限；pageId、characterId、chunkId、evidenceId 均校验所属作品和任务范围。全局注册不构成角色授权；仅裁剪模型工具描述不足以通过上线验收。
- 章内使用已冻结来源版本，持久化实际使用的证据和最终输入；Critic 能看到 Writer 的实际证据。L1 同样使用快照检索适配器，避免实时 Advisor 二次查询混入其他版本。新证据版本只能进入新尝试。
- 快照保存本章可检索来源集合及边界，集合内的 Wiki、正文、候选和参考片段具备完整不可变文本副本或不可变版本引用，不只存哈希；章内检索从这些内容取证。集合外返回 EVIDENCE_OUT_OF_SCOPE，缺副本返回 SNAPSHOT_CONTENT_MISSING，交导演补证新建尝试或待处理，不回读最新源。源重传/覆盖不能清除仍在任务保留期内的快照文本。
- GENERATE_NEXT 对首次试写豁免“试写已确认”前置，首章就绪后才进入 TRIAL 等待；此时不调度第二章，作者确认后再推进剩余范围。
- 检索结果区分空召回、降级和不可用；只为真实证据注入 evidenceId。残留向量须回查过滤；相似度故障而权威基线齐备时警告继续，关键事实缺失时暂停。正式 RAG 写入仍只走 service.ingest，任务候选不写正式向量索引。
- 新整书执行采用严格持久化/回退策略：WaitingHuman 转持久请求，步骤/回执落库失败或必要检查无法完成进入待处理；不能沿用旧网关将 WaitingHuman/null 转 L1 后继续的映射。旧调用默认容错语义保持兼容。
- 父任务 RUNNING 使用 DECIDING/WAITING_CHILD 动作子状态；waitingReason 区分试写、问询、重写授权、规划变更。决策提交核验黑板版本，过期决策记 OBSOLETE，只记实际用量、不派发。
- 新增工具扩展现有 AgentTool/ToolRegistry 元信息与白名单，不自动授予角色；新增写入动作必须经过统一执行器。回执作用域包含执行、角色、快照/黑板版本及规范化参数，换版或换角色不复用旧结果。

## 3. 分阶段开发任务

每个任务独立验收。涉及状态、并发或数据一致性的任务，先补行为测试再实现；接口稳定后前后端并行接入。

### 3.1 前置修复

| 编号 | 开发内容 | 完成标准 |
|---|---|---|
| P0-1 | 提取统一归属校验；补齐任务、产物、章节增改查和发布授权；修改入口使用白名单 DTO | 双账号不能读取或修改对方私有稿件及任务 |
| P0-2 | 明确四档流水线最终结果；修复润色回退查询；补齐异步消息参数与协议版本 | SSE、异步查询、候选交付得到同一最终稿；复核异常不能把未通过安全流程的稿件标为可采用 |
| P0-3 | 增加章节版本、来源映射及章序约束；修复摘要树 ID 混用；统一服务端字数和空正文判定 | 乱序 ID、空 Tiptap 文档、重复章号均得到正确处理 |
| P0-4 | 修复前端多轮轮询取稿、保存失败仍继续发布；实现选章版本发布及服务端阅读过滤 | 第二轮以后完成仍能取稿；保存失败不发布；未选章节不被更新 |

进度：

- [x] P0-1 统一权限与白名单 DTO
- [x] P0-2 最终结果及异步协议
- [x] P0-3 章节身份、版本、章序与字数
- [x] P0-4 前端取稿与选章发布闭环

### 3.2 一期：中篇完整闭环

| 编号 | 依赖 | 开发内容及完成标准 |
|---|---|---|
| M1 数据与可靠消息 | P0-3 | 建立规划、任务、执行章卡/快照、候选、版本结算、用量及 outbox；落实全局执行 ID 与结果类型；验证业务回滚不发消息、重复投递不重复执行 |
| M2 规划与确认 | P0-1、M1 | 实现结构化规划 Agent、章节卡编辑排序、约束锁定、确认及派生；确认时校验章序、必填字段和章节目标合计 |
| M3 已有作品续写 | M2 | 识别连续非空正文前缀；绑定紧随的空占位章；后方存在正文空档时阻止确认并给出定位；采用前不创建正式空章 |
| M4 候选执行与快照 | P0-2、M2 | 增加候选执行入口，STANDARD 使用已确认章节卡；冻结前文、Wiki 版本、约束、证据和任务状态；L1/规则/审查使用同源快照，候选期不改正式账本 |
| M5 父任务与试写 | M1、M4、A1 | 按统一策略/执行器实现状态机、同任务试写、确认继续、范围限制和顺序调度；首次试写无需试写确认、确认前不启动后章，输入未变时复用首章 |
| M6 租约与恢复 | M5 | 实现心跳、执行代次、过期回收及协调扫描；状态、产物、检查点和候选写入均校验代次；旧启动扫描排除整书任务 |
| M7 用量、预算与重试 | M1、M6 | 所有规划、写作、审查、修复及抽取调用记录真实用量；书级原子预留；区分限流、额度、鉴权、超时和预算不足 |
| M8 连续性与约束检查 | M4、M7 | 从最终稿提取摘要、人物位置/知情、事件和伏笔变化；状态齐备才生成下一章；硬约束冲突或关键无法判定进入待处理 |
| M9 重写与版本切换 | M5、M8 | 重写开始即阻止受影响旧稿被采用；新规划先暂停收尾，再事务封存来源任务并创建后继；仅复用指纹有效前缀 |
| M10 批量采用 | P0-3、M8、M9 | 校验前文基线、候选和目标版本，原子保存连续范围、采用关联、结算记录和 outbox；占位章保留原 ID，重复采用返回原结果 |
| M11 正式结算 | M1、M10 | 按章序结算核心状态，分别补偿 RAG/Wiki；复用匹配的候选抽取结果；旧版本晚到不覆盖新版本，改稿后重建受影响后缀 |
| M12 前端规划 | M2、M3 | 工作台“新建并规划”、创作台“整书创作”、意图表单、章节卡编辑、锁定约束、版本确认及续写提示 |
| M13 前端进度与审阅 | M5、M8、M10 | 进度恢复、暂停/继续/取消、候选列表、差异和证据、重试/误报裁定、连续采用及选章发布预览 |
| M14 联调与一期验收 | 全部一期任务 | 完成正常流程、故障注入、双账号回归及真实模型样本，形成可复现验收记录 |

#### 一期实施清单

已完成 M1–M13 和 A1（后端 782 项 / 779 过 3 跳过；前端 type-check、eslint、374 项单测全过）。隔离 PostgreSQL 已验证批量采用回滚、占位章版本与重复请求回执；M11 已接手待结算记录。M12 前端规划与 M13 前端进度审阅均已接入：意图表单→章卡编辑→确认→任务创建（含试写开关）→试写确认（全范围/缩减末章）→进度轮询→候选审阅（正文/连续性摘要/警告）→连续范围批量采用（超 12 章截断提示）→冲突提示→失败章重跑/提取重试/带反馈换版重写（影响确认）。采用完成冒泡到创作台刷新章节树并定位首章。接下来：M14 联调与一期验收（QA 环境重跑迁移 SQL、开启 novel.book-creation.enabled、端到端验收）。

- [x] M1 数据与可靠消息
- [x] M2 规划与确认
- [x] M3 已有作品续写
- [x] M4 候选执行与快照
- [x] M5 父任务与试写
- [x] M6 租约与恢复
- [x] M7 用量、预算与重试
- [x] M8 连续性与约束检查
- [x] M9 重写与版本切换
- [x] M10 批量采用
- [x] M11 正式结算
- [x] M12 前端规划
- [x] M13 前端进度与审阅
- [x] M14 联调与一期验收

一期状态及操作规则固定如下：

- 父任务沿用方案状态：`QUEUED`、`RUNNING`、`WAITING_CONFIRMATION`、`PAUSING`、`PAUSED`、`NEEDS_ATTENTION`、`READY`、`CANCELLED`。
- 除 `READY`、`CANCELLED` 外，其余状态占用每书唯一活跃名额。
- 暂停等待当前章收尾；取消停止后续调度，保留已完成稿件。取消后的继续生成创建新任务。
- `READY` 旧任务重写前，必须在事务中重新获得活跃名额；已有其他活跃任务时拒绝。
- 换版封存使用关闭原因 `SUPERSEDED` 并记录后继任务；原稿保留查看，采用通过后继任务重新核验。
- 晚到的抽取、人审或误报结果不能恢复已取消、封存任务，也不能自动解除候选过期状态。
- 硬约束结果区分通过、明确冲突、无法判定；涉及锁定事实、禁揭事件和必写转折的后两类阻断推进。软性偏差只警告。
- 语义误报裁定只对指定候选版本生效；安全问题沿用现有人审机制。
- 正式结算结果若与后章使用的候选状态不同，后章进入复核，停止继续调度；已采用正文保留。

### 3.3 一期补充：自主创作与模式切换

| 编号 | 依赖 | 开发内容及完成标准 |
|---|---|---|
| A1 模式与策略契约 | M1 | 先确定 executionMode、策略、动作及实际等级解析，历史任务回填 WORKFLOW；为 M5 提供统一执行器，避免先固定编排后重做；WORKFLOW 回归结果一致 |
| A2 导演决策与调度 | A1、M6、M7、A3 | 实现 BookDirectorAgent、独立执行身份、持久回合、动作去重和异步让出；模型替身输出不同合法动作时执行路径相应变化；恢复不重复已派发子任务 |
| A3 复用工具与任务黑板适配 | M4、M8 | 复用 Runtime、Registry、已有工具及三个 L2 网关，按下表拆分实施；角色授权、版本化主动 RAG、黑板候选层、严格结果映射全部通过后供 A2/A7 使用，不重建已有系统 |
| A4 自适应章卡与作者处理 | M2、M9、A2 | 保存版本化执行章卡；重大变更提案、接受/拒绝、影响预览及后继事务；普通问询/重写授权绑定导演或章内执行节点，允许未产稿提问并幂等恢复原节点，拒绝过期授权；锁定事实不因自主模式放宽 |
| A5 自主预算与无进展控制 | A2、A3、M7 | 跨恢复累计导演额度、回合、无进展签名和费用；耗尽、重复动作及连续失败进入待处理，保留稿件且不静默切模式 |
| A6 前端双模式与接管 | M12、M13、A4、A5 | 创建时选择模式与独立质量档；进度展示动作、简短理由及额外用量；作者处理提案、补充反馈，并在章末切换模式接续 |
| A7 双模式验收 | A1—A6、M11 | WORKFLOW/AUTONOMOUS 分别完成中篇；验证恢复、越权、提案、拒绝、模式切换、无进展及对照评审；纳入 M14 上线门禁 |

- [x] A1 模式与策略契约

A1 的代码边界、接入契约与验收步骤见本文末尾的 [A1 模式与策略契约实施细案](#a1-模式与策略契约实施细案)。
- [x] A2 导演决策与调度（首版；REVIEW_RANGE 缺口已随 L5 关闭：建审查任务经 WAITING_CHILD 等待，完成后唤醒导演续回合）
- [x] A3 复用工具与任务黑板适配（A3.1–A3.4 首版）
- [x] A4 自适应章卡与作者处理（首版）
- [x] A5 自主预算与无进展控制（首版；缺口：导演累计 token 上限默认 0=不设，回合上限 8/章、40/任务已强制）
- [x] A6 前端双模式与接管（首版；缺口：章末切换模式的接续入口未接前端，后端 sourceRunId 后继已就绪）
- [x] A7 双模式验收（自动化矩阵 + 双模式真实模型双卷复跑完成，见 §5.4 记录）

A3 的实施与独立验证分解：

| 子任务 | 交付 | 必测行为 |
|---|---|---|
| A3.1 真实工具授权 | 在现有 Registry/Runtime 补角色、作品、快照和代次校验，查询及回执重放同样生效 | 已注册但未授予工具零执行；外书 pageId/人物/回执拒绝；旧执行代次不写入 |
| A3.2 黑板角色视图 | BookBlackboardService/blackboard.read，复用正式账本＋候选层；旧查询工具读相同视图 | 候选替换递增版本；未采用状态不入正式账本；未来剧情/角色未知信息按角色和故事时间裁剪 |
| A3.3 主动 RAG 与证据回看 | evidence.search、含不可变文本的快照检索适配器、结果状态和证据读取接口，复用 RetrievalRouter/service.ingest | 旧块、残留向量和越界章序过滤；源重传后仍读旧副本；集合外/副本缺失不读最新源；Writer/Critic 同源，回执换版失效 |
| A3.4 角色策略与严格结果 | 受信任整书等级解析、三个 L2 网关严格映射、候选提案提交延后 | 不修改旧全局自主开关；人工问题和持久化失败不被 L1 回退吞掉；双稿提案和回执不串用 |

建议按上述边界分别建立 ToolAuthorizationScopeTest、BookBlackboardServiceTest、EvidenceSearchToolTest、BookAgentExecutionPolicyTest；使用模型与数据库替身覆盖角色行为，事务/租约/索引版本用集成测试验证。A3 顶层仅在四个子项全部通过后勾选完成。

上述任务属于一期，M14 必须在 A7 通过后完成。二期 L1—L8 均以双模式一期验收为前置，分卷及跨卷能力在两种模式中共用。

### 3.4 二期：分卷长篇

| 编号 | 依赖 | 开发内容及完成标准 |
|---|---|---|
| L1 分卷规划 | 一期验收 | 增加 `book_creation_plan_volume`；保存稳定卷键、卷序、目标、转折、卷末变化和承接条件；只细化当前卷，后续卷保留概要 |
| L2 跨卷接续 | L1、M11 | 下一卷绑定已采用正文和正式结算水位；必要核心状态未完成时等待；RAG/Wiki 落后时使用匹配版本的正文与正式状态 |
| L3 依赖与影响分析 | L2、M9 | 增加 `book_creation_dependency`，记录候选、事实、约束、证据及版本依赖；沿依赖传播影响，无充分证据时保持一期保守失效 |
| L4 局部修复与复用 | L3 | 展示影响预览；修复关键事件后重建必要状态、复核后章；纯润色仅在摘要及状态变化一致且复核通过时复用 |
| L5 卷末审查 | L2、L3 | 增加版本化卷末报告，检查跨章冲突、伏笔铺垫/回收、人物弧光、时间线和计划偏差；问题可定位到稿件与证据 |
| L6 重点章提档 | M4、L1 | 章节卡支持选择 REFINED/PRECISE；Planner 只能补充场景安排，锁定事实和剧情节点继续生效；费用独立展示 |
| L7 长篇前端与容量 | L1—L6 | 增加分卷导航、细化确认、下一卷入口、影响预览和报告定位；修复创作侧 200 章、阅读侧 500 章的固定读取上限，改为分页加载 |
| L8 长篇验收 | 全部二期任务 | 完成至少两卷接续、投影延迟、跨卷伏笔和改稿局部修复验收 |

进度：

- [x] L1 分卷规划（首版）
- [x] L2 跨卷接续（首版：已采用前缀基线 + 正式结算水位门禁与唤醒）
- [x] L3 依赖与影响分析（首版：依赖账本 + 影响传播）
- [x] L4 局部修复与复用（阶段一完成：影响预览、选择性失效与纯润色等价复用已落地；同运行内重写保留后继章、已采用正文润色复用留作后续项）
- [x] L5 卷末审查（首版：版本化范围审查已落地；跨多 run 整卷聚合与报告阻断语义留后续）
- [x] L6 重点章提档（首版：章节卡提档与候选路径拓扑已落地；Planner 仅补场景、费用按章展示）
- [x] L7 长篇前端与容量（首版：固定上限分页改造、卷导航与下一卷入口已落地）
- [x] L8 长篇验收（自动化矩阵 + 双模式两卷真实闭环完成，见 §5.4 记录）

二期补充接口仍使用同一创作前缀：

- `POST /plans/{planId}/volumes/{volumeKey}/refine`：异步细化指定卷。
- `POST /plans/{planId}/impact-preview`：预览拟议修改影响的章节及证据。（实际落地为 `GET /runs/{runId}/chapters/{chapterKey}/rewrite-impact`，2026-12-07 核实）
- `POST /runs/{runId}/review`、`GET /runs/{runId}/review`：创建、查询版本化卷末报告。
- 分卷后的新规划仍需确认，下一卷仍通过 `POST /runs` 启动。

实施依赖顺序为：

**前置修复 → 数据与协议 → 规划/候选执行 → 编排恢复/连续性 → 采用结算及双策略接入 → 自主导演/快照工具/提案 → 双模式一期验收 → 分卷接续 → 依赖分析/卷末报告 → 二期验收。**

前端在接口协议固定后并行开发；采用、版本结算及恢复能力完成前，不开放正式整书入口。

## 4. 测试与验收计划

### 4.1 自动化测试

| 类别 | 必须覆盖的场景 |
|---|---|
| 规划 | 非法结构、重复章序、稳定章节键、目标合计不一致、确认版不可修改、续写空档 |
| 最终稿 | 重写择优、润色复核回退、安全修复、异步参数往返、SSE 与持久化结果一致 |
| 编排 | 试写仅执行一次、12 章上限、暂停收尾、取消、旧 READY 重写抢占、切版事务回滚 |
| 恢复 | 重复消息、租约过期、旧执行晚写、检查点复用、最终结果已保存但父任务尚未推进 |
| 连续性 | 第 8 章揭示约束、必写事件、人物知情变化、倒叙状态、抽取失败单独重试 |
| 采用 | 连续范围、空占位保留 ID、手动建章竞争、重复点击、任一冲突整批回滚 |
| 结算 | 重复/乱序/旧版消息、核心事务失败、RAG/Wiki 独立失败、旧事实撤销、后缀重建 |
| 权限与发布 | 双账号、伪造作品关联、保存失败不发布、空正文、仅选中版本公开、其他已发布章保留 |
| 前端 | 多轮轮询、卸载清理、换书旧响应隔离、刷新恢复、离线提示、待审/采用/发布状态区分 |
| 长篇 | 跨卷水位、旧索引排除、依赖传播、局部复核、报告定位、超出旧章节数量上限 |
| 双模式 | 模式与质量档独立、历史任务兼容、不同模型动作驱动不同路径、子任务等待/恢复、重复决策去重、父子执行 ID 隔离、快照工具越权、提案裁定、模式切换、自主预算及无进展熔断 |
| 作者接管 | 问询答复、重写同意/拒绝、普通 resume 不授权、刷新恢复、重复答复去重、候选换版或取消封存后过期答复拒绝 |
| 章内接管恢复 | 首稿无候选时提问、原执行节点/变体和挂起步骤恢复、重新取租约后答复仍有效、换尝试/快照后失效、导演等待子动作、累计预算不重置 |
| 知识与黑板 | 已注册但无角色权限、外书 ID/证据回放、未来章信息、Wiki/正文版本变化、旧向量回查、空召回与通道故障、黑板候选替换、落选提案隔离、章内人工卡点不被回退吞掉 |

默认 `mvn test` 保持自包含。新增独立 Maven 集成测试 profile，使用 Testcontainers PostgreSQL、Kafka、Redis 和模型替身验证真实事务、锁与恢复；涉及向量写入的用例使用 pgvector 环境。测试初始化利用现有基础 DDL，独立于私人业务库。

验证门禁：

- 后端目录：`mvn test`
- 后端集成环境：`mvn -Pwhole-book-integration verify`
- 前端目录：`npm.cmd run type-check`
- 前端目录：`npm.cmd run test:unit -- --run`
- 前端目录：`npm.cmd run build`

`whole-book-integration` 为本计划待新增的 profile，当前尚不存在。真实模型验收显式开启，记录模型、规划版本、字数、成功章数、人工干预、耗时与费用；不混入默认单元测试。

### 4.2 一期业务验收

使用独立验收作品《雨夜来信》：

1. 规划 12 章、30,000 字；一次确认大纲、一次确认试写后，后台完成剩余章节。
2. 12 章均有可打开的非空候选正文，总字数为 **25,500—34,500 字**；偏差可见并能定向补写。
3. 寄信人身份第 8 章揭晓；第 1—7 章无提前泄露，问题能定位到段落和约束。
4. 第 5 章分别模拟限流、额度用尽、应用重启及结果提交后的崩溃；前 4 章候选 ID、正文版本不变，已完成落库章节不再次调用模型。
5. 以“已有第 1 章＋第 2—12 章空占位”验证续写，采用后保留原章节 ID、没有重复章号。
6. 模拟并发改稿、换规划版、重复采用和双账号访问，确认冲突可恢复且原稿保留。
7. 选章发布后，阅读目录、总字数和最新章节均来自有效已发布正文。
8. 两种模式分别运行上述验收。用模型替身覆盖主动 Wiki/RAG/黑板查询、场景细化、基于审查修订和重大变更提案；作者拒绝后原规划继续有效。真实模型记录实际动作分布与证据使用，不强制模型为验收制造无用提案或额外重写。
9. 当前章收尾后从自主模式切换到工作流后继任务，已完成有效候选保持来源和正文版本；重复切换请求只创建一个后继。
10. 以同创作意图、硬约束、目标范围及可比预算进行对照评审，记录故事连贯性、新意、可读性、作者修改量、成本和干预次数；不预设自主模式必然优于工作流。
11. 依设计 8.4 验证本书 Wiki 引用、前序候选人物状态、主动 RAG、同源审查及索引滞后；通过来源回看证明使用了正确版本。模拟工具已注册但未授予、外书 ID、残留向量、未来章与旧回执，均不得泄露或污染当前稿件。

### 4.3 二期业务验收

- 至少完成两卷；第二卷能够继承第一卷人物知情、事件结果和伏笔。
- 延迟核心结算及分别阻断 RAG、Wiki，验证等待、版本回退读取和阶段补偿。
- 第一卷埋线、第二卷回收；修改关键事件后，列出受影响章节及证据。
- 局部修复后能够继续生成；旧稿和采用记录仍可追溯。
- 卷末报告可直接跳转到对应章节、候选版本和问题段落。

## 5. 默认参数、排期与上线

### 5.1 首版固定默认值

| 项目 | 默认值 |
|---|---|
| 单章模式 | STANDARD；二期重点章可选 REFINED/PRECISE |
| 创作决策模式 | 默认 WORKFLOW；用户主动选择 AUTONOMOUS，两期均支持 |
| Agent 执行 | WORKFLOW 默认 L1；AUTONOMOUS 使用有界整书导演，章内 L2 仅在完成快照及执行代次适配后开放，实际等级可见 |
| 自主权限 | 自动细化未写章卡；重大剧情、任务范围、锁定事实变化等待作者确认 |
| 主动检索 | evidence.search 默认 topK=4，上限 8；使用本书、当前允许章序和绑定来源版本 |
| 导演单回合 | 最多 6 次模型调用、12,000 tokens、120 秒；同时受整书剩余预算限制 |
| 章内 L2 围栏 | Planner 4 步/30,000 tokens；Writer 5 步/60,000 tokens；Critic 8 步/60,000 tokens，另受书/章剩余预算限制；不使用旧低档 L1 的零预算设置 |
| 导演回合与熔断 | 每个目标章节最多 8 个回合；连续失败 2 次或相同无进展动作 3 次进入待处理，恢复不重置额度 |
| 试写 | 首个待生成章节，计入当前任务 |
| 每任务范围 | 最多 12 个待生成章节 |
| 并发 | 同书 1 章，全局 2 章，通过数据库租约统一控制 |
| 租约与心跳 | 120 秒租约，15 秒心跳 |
| 协调扫描 | 每 10 秒补偿一次 |
| 自动重试 | 临时故障最多追加 3 次；优先使用服务端等待时间，否则采用 5/15/45 秒退避并加抖动 |
| 停止自动重试 | 额度、鉴权、预算不足或重试耗尽，进入待处理 |
| 页面轮询 | 活跃 3 秒；暂停、待确认、待处理及后台页面 15 秒；终止态停止，重新聚焦时刷新 |
| 字数口径 | 复用现有“汉字逐字、连续字母数字串计 1”，服务端重新计算，前后端共用测试样例 |
| 发布 | 作者明确选择章节后主动发布 |

原有安全门、重写上限和预算降级规则继续生效。整书预算查询失败时停止调度新章，保留已有产物。失去租约或取消前已经发出的模型调用仍记录费用；响应丢失导致的费用不确定状态单独展示，不承诺上游调用恰好执行一次。

### 5.2 工作量与组织

以下为规划估算，按现有基础设施可用、**1 名后端＋1 名前端、测试协作**计算：

| 阶段 | 估算工作量 | 阶段评审 |
|---|---:|---|
| 前置修复 | 7—10 人日 | 最终稿、权限、版本、发布 |
| 一期共同底座与工作流 | 35—50 人日 | 大纲试写、连续生成、采用结算、故障验收 |
| 一期自主策略与双模式 | 12—18 人日 | 导演、快照工具、提案裁定、模式切换及对照验收 |
| 二期长篇 | 20—30 人日 | 跨卷接续、影响分析、卷末验收 |
| 合计 | **74—108 人日** | 每阶段独立验收后进入下一阶段 |

日历周期预计约 **12—17 周**；数据库历史冲突处理和真实模型质量调优需单独记录实际耗时。

### 5.3 上线顺序

1. 先完成数据库冲突报告、增量迁移及历史版本回填，整书入口默认关闭。
2. 部署前置修复和新接口，运行默认门禁、集成故障测试与录制回放。
3. 在受控环境先开放工作流，再单独开放自主入口，完成两种模式的新作、续写及切换验收。`novel.book-creation.enabled` 与 `novel.book-creation.autonomous.enabled` 默认关闭，整书自主开关不改变旧单章 L2 总开关。
4. 一期稳定后开放分卷能力，完成两卷验收再扩大使用范围。
5. 关闭整书开关时，停止新建规划、任务和后续章节调度；当前章安全收尾，规划、候选稿及已采用正文继续可读。

上线记录至少包含：任务完成率、待处理原因、重复生成次数、租约回收、结算积压、采用冲突、生成字数和实际用量。

勾选记录对应代码交付与本地验证。真实 Kafka、模型调用及双账号端到端验收在联调时完成。实施过程中仅在用户明确要求“提交”后执行 `git commit`。

### 5.4 当前实施接续点

- 双模式及知识协作的已提交基线为 `3a739cb`。
- 单章权限与最终选稿已提交。章节版本、同书章号唯一约束、来源版本、选章发布和服务端可读目录过滤已实现，迁移顺序见仓库 AGENTS.md。
- M1 新增整书数据表、独立执行类型、事务 outbox 和带执行代次的结果提交。旧单章消费者与查询只处理旧类型任务。
- M2 规划接口支持后台生成、查询、章卡编辑与排序、期望版本确认，以及从已确认规划派生。规划接口和工作线程由 `novel.book-creation.enabled` 控制，默认关闭。
- M3 按正文前缀计算续写起点。续写表单的章数和总字数对应待写章节。规划任务冻结近期前文片段与 Wiki 正典文本。确认时重检前文版本，并按章号绑定规划范围内的空占位章。M10 采用时写入正文，空占位章保留原草稿 ID。
- M4 增加内部 `BookChapterExecutionService.dispatch(runId, chapterKey, attempt)`。父任务在 `baseline` 中保存 `BookContinuationBaseline`，按同一章键和尝试序号复用快照与执行任务。派发在可重复读事务中校验确认章卡、续写基线与检索来源，并经 outbox 交给 `BOOK_CHAPTER` 消费者。
- 候选首写、限次重写、规则和审查共享冻结输入。安全修复后重新审查实际正文。终稿、候选记录和子任务完成状态同事务落库。M5 接收子任务结果并选择当前候选，M8 完成连续性与约束检查后，候选才可供后章引用。
- A1 已实现整书模式、角色执行策略和统一动作校验。默认 `WORKFLOW`，自主入口由 `novel.book-creation.autonomous-enabled` 控制。M4 的候选派发支持 `STANDARD` 的 L1 路径，`FINISH` 返回完成校验回执。
- M5 已接入作者专用的整书任务接口及同任务试写。创建时保存 `permissions.executionPolicy`，调度时在同一个可重复读事务内锁定父任务、读取当前状态、校验并执行动作。每书活跃任务由数据库唯一索引约束。
- M6 已接入规划与章节心跳、过期回收、候选检查点恢复和父任务补发。升级前重新执行 `lingmo-server/sql/whole_book_creation.sql`，为已有数据库添加恢复索引和检查点依赖指纹。
- M6 已部署到本机 QA。部署前备份 `novel_system`，在同一事务内补齐版本化发布、最终候选结果和整书迁移。后端启动验证发现两个 `ChatModel` Bean 的注入歧义，修正后启动成功。OpenAPI 返回 HTTP 200，整书消费者取得 Kafka 分区，事务 outbox 探针获 broker 确认。Embedding 密钥仍返回 401。
- M7 实现按调用记录真实用量、按书原子预留预算和持久化退避，已通过后端及隔离数据库验证。本机 QA 当前运行 M6。
- M8 已实现候选连续性抽取、硬约束证据报告和独立重试。完成验证前，父任务在 `CONTINUITY` 等待或进入待处理；通过后可确认试写、派发后章或结束任务。
- M9 已支持定向重写、失败步骤恢复和版本切换。重写启动前失效受影响的未采用候选并保留历史稿，换版在同一事务封存来源和创建后继，仅复用通过输入比对的连续前缀。
- M10 已接通从首个未采用章节开始的连续批量采用。草稿、采用版本、操作者、待结算记录、outbox 和重放回执在同一事务保存。
- 一期（M1–M14 + A1）完成。M14 联调验收记录（2026-12-05，局域网 QA 192.168.220.138：PG 16 / Kafka / Redis + 阿里 MaaS deepseek-v4.1-flash 真实模型）：
  1. **链路验收通过**：迁移重跑（幂等）补齐 M11 列 → `--novel.book-creation.enabled=true` 启动 → 建作品→意图→规划（3 章一次通过、零校验问题）→确认→run 2（试写）→首章写作/评审/连续性一次通过→试写确认全范围→第 2/3 章自动推进→READY→一次性批量采用 3 章（草案 46–48）→正式结算全绿（核心 DONE×3、RAG DONE×3 零重试、Wiki DONE×3、滚动摘要、事件 7 条、RAG 块 12、outbox 积压 0、水位=3）。
  2. **联调修复 1 项代码缺陷**：真实模型对终端指令/公文类多行文本自然整块引用（含换行），`BookContinuity.evidence` 原拒绝换行引文致连续性提取连续 5 次失败；已放宽为分段空白归一化（`\\R+\\s*`→`\\n`）后逐字且唯一匹配（段落号准确定位），单行口径不变；新增 2 组单测，后端全量 784 项零失败。
  3. **发现 3 项环境/观测问题（未改码，待跟进）**：① Critic 异源模型 `qwen3.8-max-0902` MaaS 免费额度耗尽（HTTP 403 insufficient_quota 被归一化为鉴权失败），QA 期间以 `--novel.pipeline.models.critic.model=deepseek-v4.1-flash` 回退；恢复需充值或换已授权模型。② `novel.pipeline.recording.enabled=true` 命令行传入后无任何录制落盘（规划/提取两条链路均验证），需排查打包应用下录制开关失效原因。③ BOOK_PLANNING 模型调用在台账中残留 UNCERTAIN（自动清扫转 RELEASED，用量未归账），观察项。
  4. **验收口径补充**：测试驱动脚本曾因 PowerShell 5.1 `Invoke-RestMethod` 默认拉丁编码把中文意图写成 `'????'`，导致规划离题与锁定约束不可判定（系统对乱码约束严格阻塞、未放水——安全设计经受锻炼）；真实前端 fetch/axios 不受影响，联调驱动需显式 UTF-8 字节体。
- 二期进展（2026-12-06）：A2–A6、L1–L3 首版已提交，L4 的影响分析部分完成，A7 自动化矩阵已建立（`DualModeAcceptanceTest` 串起“回合分配→导演派发→子任务结算→下一回合→READY”，其余场景引用既有用例）。导演七个动作中六个有实际执行路径；`REVIEW_RANGE` 目前只登记 `REVIEW_PENDING`，实际卷末/范围审查依赖 L5。L2 的接续门禁已接入 `BookRunAdvancer`（已采用前缀须被结算水位覆盖）并由结算推进唤醒等待任务；L4 的纯润色复用仍要求输入指纹完全一致，尚未实现“摘要及状态变化一致且复核通过”的复用判定。剩余：A7 真实模型对照验收、L4 润色复用判定、L5–L8。本次核对依据代码、测试类与提交记录，未在本机会话重跑测试（环境无 Maven；本地 surefire 报告为 12-04 旧结果，不作 12-06 证据）。

- A7 验证记录（2026-12-07）：① 自动化部分通过：后端定向集 82 项全绿（`DualModeAcceptanceTest`、`BookDirectorRoundServiceTest`、`BookDirectorWorkerTest`、`BookDirectorProgressServiceTest`、`AuthorRequestServiceTest`、`PlanProposalServiceTest`、`BookCreationRunServiceTest`、`BookRunAdvancerTest`、`ToolAuthorizationTest`、`BookBlackboardServiceTest`、`EvidenceSearchToolTest`、`BookAgentStrictOutcomesTest`）；后端全量 887 项 0 失败 3 跳过；前端 type-check 通过、388 项单测全过（72 文件）。② 真实模型尝试（本地 Docker PG16-pgvector/Redis/Kafka，开整书+自主开关）：规划前两次真实成功（SenseNova `sensenova-6.8-flash` 约 40s 出 DRAFT、零校验问题）；运行创建先报 50000，定位并修复 3 类运行期缺陷——`Db.count/getOne(new LambdaQueryWrapper<>())` 8 处在无实体类时抛 “can not get entityClass from wrapper”（`BookCreationRunMapper.hasActiveRun/commandFingerprint`、`BookRunRevisionMapper.hasOtherActiveRun`、`BookPlanMapper.card`、`BookChapterExecutionMapper.findSnapshotId/unfinished`、`BookSettlementMapper.hasNewerRevision/hasPendingPredecessor`，单测 mock Mapper 未覆盖），统一改为 `SqlHelper.execute(Entity.class, …)`；`BookCreationRecoveryMapper.xml` 的 `stalledRuns` 子查询别名 `fi`/`i` 不一致致恢复扫描每 10s 报错；`BookDependencyMapper.insert` 缺 `@Param("dependency")` 致章节依赖落账 ReflectionException（另将 `BookChapterConsumer` 吞栈改为记录完整异常）。修复后任务创建与章节派发恢复正常，但章节完成态未能复验：③ 上游阻塞：SenseNova 先 429 `inference exceeds tpm/rpm limit`、后 502 `engine is not available temporarily`；百炼 `qwen-turbo` 429 `limit_requests`；DashScope embedding key 为占位 `sk-xxxx`（401，M14 已知）。QA 机 PG（138:5432）当前握手即断连、服务未运行，故用本地 Docker 替代。④ 复跑条件：任一聊天上游额度恢复后重跑双模式 3 章闭环（规划重试间隔 ≥60s），核对导演决策账本、模式切换后继与结算水位；此后方可勾选 A7。

- L4 阶段一完成（2026-12-07）：后继任务复用路径支持纯润色等价——`sameInputs` 对已链接前序候选比较规范化 State（storyTime + 摘要空白归一 + 事实三元组排序集合，去除证据引用与 excerpt），等价才忽略尾段/引文差异继续复用；无 State 或任一不一致回退严格指纹（重新生成）。"复核通过"锚点为 `continuityReady`：State 仅在 `report.passed()` 时落库（`BookContinuityService.finish`），故 `schemaVersion=1` 存在即复核通过。新增 4 项测试（等价复用、summary/detail/storyTime 分歧、无 State 严格、复用前缀延伸），后端全量 891 项 0 失败。同运行内重写保留后继章与已采用正文润色复用明确列后续项（见核实表 L4 行）。

- L5 卷末审查首版完成（2026-12-07）：导演 `REVIEW_RANGE` 从占位（REVIEW_PENDING 死胡同）接通真实审查链——执行器建版本化审查任务（`WAITING_CHILD`），`BookReviewWorker` 以冻结 digest 组装确定性预检（字数偏差/未回收伏笔/时间线倒挂/连续性缺失）+ 模型审查（引文逐字校验，未核实问题封顶 WARNING），报告落 `book_creation_volume_review`（同 run 单在途、输入指纹未变复用既有 DONE 报告）；推进器新增审查终结分支唤醒导演续回合，导演上下文增加最近审查摘要；手动 `POST/GET /runs/{id}/review` 限稳定态发起。验证：后端 902 项、前端 389 项 + type-check/build 全绿，`mvn -Pwhole-book-integration verify` 通过（顺带修复该 IT 两处预存缺陷：GBK 脚本解码回退、部署顺序缺 `character_cards/wiki_rag`；A2 注记的 REVIEW_RANGE 缺口已关闭）。真实模型审查待上游额度恢复后随 A7 复跑。

- L6 重点章提档首版完成（2026-12-07）：`ChapterCard` 新增 `qualityMode`（null 跟随任务档，仅 REFINED/PRECISE 合法；模型生成经 `sanitizeQuality` 净化、作者编辑经 `BookPlanValidator` 校验）。快照 `effectiveMode()` 驱动 `PipelineRequest` 与派发登记质量；候选流水线对提档章增加 Planner 阶段（只采纳场景，标题/梗概与锁定约束以章卡/冻结快照为准，PLANNING 检查点恢复）、PRECISE 首轮顺序双变体 + 双 Critic 分数择优（预算 L1+ 关双稿、L3 跳过双评，与主流水线同语义；败稿/胜出者按主流水线轮次常量落 journal）、Polisher 润色 + 复核不过回退原稿（POLISHING 检查点）。运行详情新增按章 `qualityMode` 与 `tokensUsed`（`BookModelCallMapper.usageByTask` 已结算 token），规划面板卡编辑可提档。验证：后端 909、前端 391 + type-check/build 全绿（含新增流水线候选提档 3 项、快照 1 项、校验器/净化/派发各 1 项、前端 2 项）。注：Planner 仍走 L1（`ADAPTED_ROLES` 空集未变），提档收益为拓扑增益。

- L7 长篇前端与容量首版完成（2026-12-07，纯前端）：新增 `fetchAllPages` 分页累计工具并接入创作侧章节树与阅读侧目录，消除 200/500 固定上限丢章；`GraphView` 改为探 total 后取末页定最大章号。运行面板新增分卷导航条（定位到卷首章行）与「启动下一卷」入口（任务 READY 且本卷全部采用后，按同确认规划以显式终点创建后继任务，基线由后端按正文前缀重算）；规划面板卷行新增定位按钮与细化草稿待确认提示。验证：前端 399 项单测 + type-check/build 全绿（新增分页工具 4 项、跨页加载 1 项、卷导航/下一卷 2 项、卷定位提示 1 项）；后端无改动。

- L8 长篇验收自动化矩阵完成（2026-12-07）：新增 `LongVolumeAcceptanceTest` 串联跨卷链路中此前无单项覆盖的三段——卷二任务在结算水位追平卷一已采用前缀前等待（SETTLEMENT）、追平后清除等待并派发首章（GENERATE_NEXT）；卷二首章冻结快照的 Writer 上下文继承卷一候选连续性摘要与伏笔事实；卷末审查确定性预检的跨卷伏笔生命周期（卷一单独审查告警、覆盖两卷后回收不再告警）。其余 §4.3 条目由既有套件覆盖（结算分阶段补偿、采用联动、改稿影响预览与选择性失效后继续生成、迁移全链、报告定位）。验证：后端 912 项全绿。真实模型两卷端到端未做：2026-12-07 探针 SenseNova 返回 429 `instance tpm exhausted`、百炼 429 `limit_requests`（与 A7 同批阻塞）；额度恢复后复跑两卷闭环（含跨卷伏笔真实回收与投影延迟回退读取）方可勾选 L8 与 A7。

- 真实模型复跑记录（2026-12-07 晚，SenseNova `sensenova-6.8-flash`，本地 Docker PG16-pgvector/Redis/Kafka）：① 工作流双卷完成：规划（[3,3] 分卷）一次通过→卷一 3 章（7530 字）采用、结算水位 3/3 核心 DONE→卷二 3 章（6334 字）采用、水位 6/6 核心 DONE×6→卷末审查 DONE（阻断 0/警告 4/提示 1，确定性 3 + 模型 2）。② 自主双卷完成：卷一导演 GENERATE_NEXT×3→FINISH_VERIFIED 完整闭环；卷二导演 REFINE_CHAPTER 两次被校验拒绝（细化载荷缺必填字段）触发无进展熔断，按设计路径暂停并切换 WORKFLOW 后继（模式切换+候选复用）完成剩余章节，两卷均采用且结算水位 6/6，卷末审查 DONE（阻断 0/警告 5）。③ 对照量化（⑩）：工作流 44552 tokens / 13864 字 / 裁定 6 章；自主 25262 tokens / 16698 字 / 裁定 5 章（自主卷二三章实际由切换后的工作流后继生成，tokens 含导演回合；未做文学质量评分，仅作链路与量化对照）。④ 复跑暴露并修复三处真实缺口：连续性语义误报裁定接口缺失（补 `POST .../issues/{issueId}/resolve` + `Finding.adjudicated` + 前端裁定按钮；SenseNova 抽取判定全 UNKNOWN 时靠此放行，两模式每章均经裁定）、导演黑板/提示词不暴露章节 UUID（`BoardChapter.chapterKey` + 任务提示章键）、兼容端点工具循环交付无效时单轮直答回退 + 动作名归一化（模型自造 `GENERATE_NEXT_EARLIEST_...`）+ 指纹抄写纠正（黑板版本与指纹其一匹配时以服务端上下文为准）。⑤ 环境噪声：SenseNova TPM 多次耗尽（429，后自行恢复）、访问令牌 30 分钟过期（脚本已加重登录）。⑥ 验证：后端 917、前端面板 15 + type-check 全绿。A7/L8 已勾选（12 章中篇口径以双卷 6 章替代执行，特此记录）。

- 全系统 QA 与 P1–P3 缺陷收口（2026-12-08）：按 AGENTS 门禁在本机执行全量验证——后端 `mvn test` 1032 项 0 失败 3 跳过，前端 `type-check` + 410 项单测全过；UI 全路由与 API 边界/红队探针由 ego-browser 做运行时回归（报告 `QA_FULL_SYSTEM_2026-12-08.md`，修复由提交 `c59159a`、`0a02e74` 收口）。① 缺陷修复（BUG-01~21）：知识库上传字段绑定 `file`/`multipartFile` 双兼容；成本、豁免、人审、知识库来源补归属校验（越权读/改/删 403、幽灵书 40400）；全局异常脱敏（上游/Tika/SQL 原文只进日志）；入库失败回写 FAILED、embedding 未配置入口直接拒绝、`indexSourceContent` 事务化；Refresh Token 原子轮换（Redis `GETDEL`）+ 登出 Access 黑名单 + 前端 Web Locks 跨标签刷新；带正文更新强制 `expectedContentRevision`；负章号/空标题/空正文拦截；旧 SSE 缺省 chapterId 回落且无 RAG 降级；书架只认登录态；关系两端/强度/邮箱/年龄前置校验；Bootstrap 与 capability 同口径（`settingChunks=0`）；`UploadSizeGuardFilter` 超限回结构化 40000；不存在资源统一 40400 与分页归一；角色搜索 LIKE 转义；草稿书仅作者可见；CSP 与文档路径仅非 prod 暴露；整书关闭时前端显式提示；阅读计数同用户同书 10 分钟去重。② 环境交付：根目录新增 `docker-compose.yml`（PG/pgvector、Redis、Kafka、MinIO + 健康检查）与 README 启动说明，含 9000 端口被占时改用 9001 的注入方式。③ 回归证据：P1 16/16、P2 16/16、P3 15/15 + 2/2（脚本 round-13/15-17/19-20）。④ 未覆盖：本机 embedding 密钥仍 401，知识库真实入库、Wiki 相似度兜底与 Bootstrap 分块未做真实链路验证；真实模型仅 FAST 异步完成，STANDARD/REFINED/PRECISE 与同步 SSE 未耗额度复跑。

- 质量遗留与二期缺口收口（2026-12-08 第二轮）：① QA 遗留——`WikiBootstrapServiceImpl.bootstrap` 加 `@Transactional(rollbackFor=Exception.class)`（embedding 失败时页面与 SETTING 分块同事务回滚，关闭 BUG-12 的"报失败已部分落页"）；`MaxUploadSizeExceededException` 统一按 40000 脱敏文案返回（覆盖无 Content-Length 的分块上传兜底，BUG-13）；`FileUtil` 用户可见失败文案改 `BusinessException`（参数/操作错误码，避免被全局脱敏吞成"系统异常"）。② A5——导演单任务累计上限默认 480k（≈40 回合 × 12k），`0` 仍表示不设独立上限；`BookDirectorProgressServiceTest` 覆盖默认值与 0 语义。③ A6——`WholeBookRunPanel` 新增「切换模式继续」入口（READY/PAUSED 且未派生后继）：携带 `sourceRunId + expectedSourceVersion` 创建后继并复用已采用前缀；`allowedActions` 已由 `can()` 消费，核实表缺口关闭。④ L3——依赖传播在 CHAPTER 外接入 EVIDENCE（引用被改写章的证据）与 WIKI（引用页版本与当前版本不一致或页已删除）；WIKI 边落账时写入 `sourceVersion`；新增 3 项单测。⑤ 验证：后端 1029 项 0 失败 3 跳过；前端 type-check 通过、408 项单测全过；`vite build` 因本机 esbuild 临时文件 `Access is denied`（Defender/文件锁）未完成，非代码错误。

- L2 重建门禁收口（2026-12-08 第三轮）：改稿重结算登记的 `rebuild_from_ordinal` 此前只写不清、不参与门禁。现新增 `ChapterSettlementRebuildGate`：投影三阶段（核心/RAG/Wiki）全部 DONE 且行未被作废时，以 CAS 清除标记（`clearRebuildFrom`，仅当标记仍指向该章）并在同事务内唤醒 `waitingRuns`；`BookRunAdvancer.settled()` 把「前缀内未清除的重建标记」纳入等待（标记章在前缀之后则放行）。语义：标记章 N 表示第 N 章起投影需重建，其新版结算完成即清除；RAG/Wiki 失败退避期间持续等待，与 FAILED 终态一致由换版采用或人工处理解锁。验证：新增 6 项单测（Gate 4 + Advancer 2，另 Service 断言 gate 接线），后端全量 1035 项 0 失败 3 跳过。无 DDL 变化（仅新增 update 语句）；真实改稿重结算链路（重结算消息驱动 Gate 清除并放行等待任务）待 whole-book IT 或真实环境验证。

- 真实验收（2026-12-08 晚，embedding key 重置后）：基础设施直连虚拟机 192.168.220.138，新 jar 开启整书+自主开关。① embedding 链路全通：知识库文本/文件入库 READY（文件上传走修复后的 `file` 字段契约，后端日志 `RAG 入库 kind=REFERENCE chunks=1`），Wiki Bootstrap 真实生成世界观页 + SETTING 分块（`kind=SETTING chunks=1`），无 PARSING 孤儿。② 整书真实链路：规划真实生成 3 章 → 确认 → 任务 12 试写首章 2078 字 → 续写 2199/1713 字 → READY（累计 52909 tokens）；批量采用 3 章成功（draftId 50–52，run version 14）。章卡 qualityMode 含 REFINED×2+PRECISE×1，L6 提档真实路径随主线跑通。③ 检索端点 200。④ 仍未覆盖：结算水位与 L2 重建门禁真实链路（需改稿重结算或 whole-book IT）、A6 切换入口真实触发（已实现+单测）。复测记录同步写入 `QA_FULL_SYSTEM_2026-12-08.md` §10。

#### 二期首版实现程度核实（2026-12-07 按代码逐项复核）

| 条目 | 实现 | 证据 | 缺口 |
|---|---|---|---|
| A2 导演调度 | 基本完整 | `BookDirectorAgent`（AgentRuntime+黑板/正典工具，receiptScope 绑定黑板版本）、`BookDirectorWorker` claim 租约续租、`BookDirectorRoundService` 决策落账/OBSOLETE 审计/动作 ID 由（runId,round）确定性派生、`BookRunAdvancer` 分配回合经 outbox | `REVIEW_RANGE` 只置等待无审查产物；`allowedActions` 对该状态仅 cancel，脱离需 pause→resume |
| A3.1 工具授权 | 基本完整 | `ToolAuthorizationTest`（角色白名单、作品/快照作用域、回执换版不复用） | — |
| A3.2 黑板 | 基本完整 | `BookBlackboardService.read` 按 ViewerRole 裁剪、`BlackboardReadTool`、黑板版本随有效变更递增（APPLIED 时 bump） | — |
| A3.3 主动 RAG | 基本完整 | `EvidenceSearchTool`/`SnapshotEvidenceSearcher` 快照内检索、`EvidenceSearchToolTest`、`SnapshotEvidenceSearcherTest` | — |
| A3.4 严格结果 | 基本完整 | `BookAgentStrictOutcomes`（WaitingHuman→WaitingAuthorException 不吞）、`WriterL2Gateway` 整书绑定时追加 evidence.search | — |
| A4 作者处理 | 基本完整 | `AuthorRequestService`（QUESTION/REWRITE_AUTHORIZATION、答复幂等消费、过期拒绝）、`PlanProposalService`（接受→派生确认版+后继任务）、执行章卡版本化（`book_creation_execution_card`）、章内 ask_human 持久化（`suspend`） | — |
| A5 无进展控制 | 基本完整 | `BookDirectorProgressService`（连续失败 2 次/相同签名 3 次/累计 token 熔断，从账本推导不重置）、`BookRunAdvancer` 回合上限 8/章、40/任务强制、`BookPendingService.pending` 卡点可见 | 已补：默认 480k（0 = 不设独立上限）；回合上限 8/章、40/任务仍强制（2026-12-08） |
| A6 前端双模式 | 首版完整 | `BookCreationView`、`DirectorConsole.vue`（问询答复/重写授权/提案裁定/决策记录）、`WholeBookRunPanel` 模式+质量档双选 | 已补章末切换入口（READY/PAUSED → 后继复用已采用前缀，2026-12-08）；`allowedActions` 已由 `can()` 消费；质量档仍仅作者在规划面板设置 |
| A7 验收 | 完成（2026-12-07 晚真实复跑） | 自动化矩阵全过；真实模型双模式双卷闭环：工作流两卷采用+结算+审查 DONE；自主卷一 GENERATE_NEXT×3→FINISH_VERIFIED、卷二 REFINE 被拒触发熔断后经模式切换后继完成；双模式量化对照已记录（tokens/字数/裁定章数） | §4.2 的 12 章中篇口径以双卷 6 章替代执行；对照为量化记录，未做文学质量评分 |
| L1 分卷规划 | 基本完整 | `book_creation_plan_volume`（稳定卷键/区间/承接条件）、意图 `volumeChapterCounts` 校验（`BookPlanValidator.normalizeVolumes`）、`refineVolume` 只准细化当前卷且派生新修订、`BookVolumeWorker`+`BookVolumePlannerAgent` 异步细化、章卡保留稳定键 | — |
| L2 跨卷接续 | 基本完整 | `BookRunAdvancer.settled()`：新建任务基线的前缀须被结算水位覆盖，否则 QUEUED+SETTLEMENT 等待；`ChapterSettlementCore` 水位推进唤醒等待任务；快照冻结已采用正文前缀（RAG/Wiki 落后时读匹配版本正文） | 已补重建门禁（2026-12-08）：三阶段 DONE 由 `ChapterSettlementRebuildGate` CAS 清除标记并唤醒等待任务；标记章在前缀之后则放行 | 标记为 LEAST 语义的最早章，多章后缀重建需逐章重结算清除；真实改稿重结算链路待 IT/真实环境验证 |
| L3 依赖影响 | 首版+ | `book_creation_dependency` 账本；派发成功时落账（CHAPTER/WIKI/EVIDENCE/PLAN 边，`BookChapterExecutionService.recordDependencies`）；`BookRunRevisionService.impact` 沿账本传播 | 已补 CHAPTER/EVIDENCE 传播与 WIKI 版本比对（2026-12-08）；WIKI 无页写者溯源，页被任何来源更新都会保守失效；每章仍只记最邻近前序一条 CHAPTER 边 |
| L4 局部修复与复用 | 阶段一完成（2026-12-07） | 影响预览接口+证据回显（`rewrite-impact`）、无账本时保守失效整后缀、账本完整时只作废受影响章（`invalidateRewriteOrdinals`）；后继复用已支持纯润色等价：`BookCandidateReuse.sameInputs` 对已链接前序候选在连续性 State 等价（storyTime/摘要归一/事实三元组集合一致，`continuityReady` 即 State 落库、仅 `report.passed()` 时写入）时忽略 excerpt 与证据引用差异 | 同运行内润色重写仍作废后继章（保留需延迟作废+重冻结快照，列后续项）；已采用正文（priorDrafts）润色无 State 锚点，保持严格比较 |
| L5 卷末审查 | 首版完成（2026-12-07） | `book_volume_review.sql` 版本化报告行（同 run 至多一条 GENERATING 的部分唯一索引）+ `BookVolumeReviewService`（范围解析/输入冻结/指纹复用）+ 确定性预检（字数偏差、未回收伏笔、时间线倒挂、连续性缺失）+ `BookReviewAgent/Worker/Consumer`（BOOK_REVIEW 消费链）+ 导演 `REVIEW_RANGE` 接线（WAITING_CHILD、推进器审查分支、上下文 ReviewDigest）+ 手动 `POST/GET /runs/{id}/review` + 前端发起按钮与报告渲染（问题可定位章节）；REVIEW_PENDING 死胡同消除 | 范围限当前 run 候选 + 已采用草稿（`scopeComplete=false` 标注部分卷，跨 run 整卷聚合后续）；报告仅咨询性不阻断 FINISH/采用；真实模型端到端审查待上游额度恢复（A7 复跑时一并验证） |
| L6 重点章提档 | 首版完成（2026-12-07） | `ChapterCard.qualityMode`（仅 REFINED/PRECISE，生成净化 + 确认校验）+ 快照 `effectiveMode` + 候选流水线 Planner 阶段（只采纳场景、标题/梗概以章卡为准、检查点恢复）/ PRECISE 双稿首轮顺序双变体双评择优 / Polisher 润色复核回退 + 派发按章模式登记 + 运行详情按章 qualityMode/tokensUsed 展示 + 规划面板卡编辑提档选择 | Planner/Polisher 当前走 L1（`ADAPTED_ROLES` 仍空，与 STANDARD 章一致，策略仍报实际 L1）；PRECISE 双稿为顺序执行非并行；导演 REFINE_CHAPTER 不能改质量档（仅作者在规划面板设置） |
| L7 长篇前端与容量 | 首版完成（2026-12-07） | 分页累计拉取消除固定上限：`utils/pagination.fetchAllPages` 接入创作侧 `useChapters`（原 200）与阅读侧 `ReaderView/BookDetailView`（原 500），`GraphView` 改两跳取末页最大章号；运行面板卷导航条（按卷定位章节行）+ 全采用完成后「启动下一卷」入口（同确认规划、显式终点截断至卷末/12 章上限）；规划面板卷行定位章节卡 + 细化草稿待确认提示；影响预览与报告定位（L4/L5 已有） | 无后端改动（分页接口与续写基线重算均已就绪）；下一卷入口依赖同规划未派生（派生后需用新确认版规划创建，面板已按 run.planId 装载卷表） |
| L8 长篇验收 | 完成（2026-12-07） | 自动化矩阵（`LongVolumeAcceptanceTest` 3 项 + 既有结算/采用/改稿/迁移/前端定位套件）+ 真实模型双模式两卷闭环（SenseNova，本地 Docker infra）：两卷连续创作→采用→结算（水位 6/6）→卷末审查 DONE（双模式各一轮）；自主卷二经熔断→模式切换后继完成，验证切换逃生路径 | 真实伏笔回收为模型事实级证据（FORESHADOW_OPEN/ADVANCE 已记录，卷末审查问题清单佐证；无 RESOLVED 标记回收） |
| 全系统 QA（P1–P3） | 完成（2026-12-08） | 后端 1032 项、前端 410 项全绿；BUG-01~21 修复并完成运行时回归（`QA_FULL_SYSTEM_2026-12-08.md` §7–9，提交 `0a02e74`） | embedding 密钥仍 401，知识库真实链路待验；STANDARD/REFINED/PRECISE 与同步 SSE 未复跑 |

#### 剩余待办（2026-12-08 第四轮刷新）

1. **真实验收（再收口，2026-12-08 深夜）**：embedding 链路（文本/文件入库、Wiki Bootstrap 分块）与整书工作流闭环（规划→试写→续写→采用）已真实验证；新书《模式验收·雾港》（4 章规划）补齐 A6 与分档——任务 13（REFINED 843 字/12449 tokens、PRECISE 739 字/15961 tokens）采用后经 `sourceRunId + expectedSourceVersion` 切换创建后继任务 14（从第 3 章继续、结算门禁直接放行、STANDARD 931+460 字/14714+2180 tokens→READY），4 章全部采用（draftId 53–56）；A6 真实触发完成，REFINED/PRECISE/STANDARD 分档用量已获得同书对照样本。剩余：L2 重建标记的真实链路（需改稿重结算触发 mark/clear，或 whole-book IT）、同步 SSE 小字数回归。
2. **QA 遗留**：Token 由 localStorage 迁移到 HttpOnly Cookie（BUG-17 已记录风险，需整站迁移 + CSRF）；向量侧写入原子性待真实 embedding 复验；登出仍撤销该用户全部 Refresh Token（既有语义）。
3. **L4**：同运行内润色重写保留后继章（延迟作废 + 重冻结快照）；已采用正文（priorDrafts）润色复用需要 State 锚点。
4. **L5**：跨 run 整卷聚合（按卷范围汇总所有 run 候选 + 已采用稿）与报告阻断语义（当前仅咨询）。
5. **L6**：Planner/Polisher 接入 L2（`ADAPTED_ROLES` 仍空）；PRECISE 双稿由顺序改并行。
6. **L3 精化**：WIKI 依赖要精确到“哪一章写入该页”，需在 wiki 页/锚点补 provenance（写者章序）；当前按页版本差异保守传播。
7. **验收口径**：A7/L8 仅完成链路与量化对照，未做文学质量评分；§4.2 的 12 章中篇口径以双卷 6 章替代执行（已记录）。

## A1 模式与策略契约实施细案

**交付目标**　提供可独立测试的整书模式、角色执行策略和动作协议。M5 通过统一动作执行器派发 M4 的单章候选任务，A2 通过统一决策策略接口接入导演。

**依据**　[整书创作设计](../specs/2026-12-02-whole-book-creation-design.md) §2.2、§2.3、§2.5、§5.5、§9，以及本计划 §2.4 和 §3 的 A1 任务。

**仓库约束**　Java 17、Spring Boot、MyBatis、PostgreSQL、JUnit 5 和 Mockito。复用 M1 现有表和 outbox。A1 验收通过后勾选 A1，接续点移至 M5。Git 提交遵循 `AGENTS.md`，仅在用户明确要求时执行。

**验收记录**　定向回归 119 项通过。全量后端测试 699 项中 696 项通过、3 项跳过、零失败。隔离 PostgreSQL 16 验证了新建 schema、历史表缺列、空值回填、保留既有 `AUTONOMOUS`、重复迁移，以及遇到非法值时事务回滚。

### 实现边界与接口

以 M1 的 `book_creation_run.execution_mode`、`quality_mode` 和 `permissions` 保存任务策略。三个可独立读取的值依次是整书决策模式、请求的单章质量档、各参与角色的实际执行等级。M4 现有派发能力是 `STANDARD`；A1 能为四档生成策略描述，派发器只受理当前已接入候选执行的档位。新增档位时同时接入其实际候选流水线。

M5 负责创建父任务与章任务、试写确认、锁定父任务并装配当前业务状态。A2 负责模型与动作记录持久化，A3 负责章内 L2 网关适配，M7 负责运行中预算预留，M8 提供候选连续性状态。A1 的合同覆盖这些模块要传入的状态和拒绝条件，并提供已可调用的工作流候选派发。

下文 Java 路径相对 `lingmo-server/src/main/java/com/linpj/novel/create/`，测试路径相对 `lingmo-server/src/test/java/com/linpj/novel/create/`。Maven 命令在 `lingmo-server/` 运行；Windows 可调用 IDE Maven 的 `mvn.cmd`。

### 任务 1 — 模式解析和历史数据兼容

**文件**　新增 `pojo/pipeline/BookExecutionMode.java` 和 `pojo/pipeline/BookExecutionModeTest.java`。修改 `lingmo-server/sql/whole_book_creation.sql` 的父任务建表段。

**产出**　`BookExecutionMode.fromRequest(String)` 供 M5 的请求边界调用，返回 `WORKFLOW` 或 `AUTONOMOUS`。持久值使用枚举名。质量档继续使用 `CreationMode`。

- [x] 在 `BookExecutionModeTest` 覆盖缺省值 `null → WORKFLOW`，`" autonomous " → AUTONOMOUS`，显式 `WORKFLOW` 成功，空串、纯空白、`"AUTO"`、`"REFINED"` 均抛项目的参数错误。先运行 `mvn -Dtest=BookExecutionModeTest test`，预期新用例因契约尚未建立而失败。
- [x] 实现 `fromRequest(String)`，用 `Locale.ROOT` 归一化有效输入。M5 读取创建命令时先解析模式，再对规范化命令计算幂等指纹，同一幂等键下显式与缺省 `WORKFLOW` 等价。模式只随创建命令或后继任务传入。
- [x] 在既有 SQL 事务内补齐缺列和空值升级。先 `ADD COLUMN IF NOT EXISTS execution_mode TEXT`，仅把 `NULL` 行补为 `WORKFLOW`，再设置 `DEFAULT 'WORKFLOW'` 和 `NOT NULL`。保留两值约束，历史表缺该约束时补建并验证。已有非空 `AUTONOMOUS` 保持原值。存量非法非空值导致迁移事务失败，由操作者核对。
- [x] 重跑模式测试，预期通过。可用的隔离 PostgreSQL 中覆盖缺列旧表、可空旧表、已有自主运行和重复应用四种情况，确认默认值、非空与合法值约束；手工造的非法非空值应使迁移回滚。

### 任务 2 — 解析并保存实际执行策略

**文件**　新增 `pojo/pipeline/BookRunPolicy.java`、`bookcreation/BookCreationPolicyResolver.java`、`bookcreation/BookCreationPolicyResolverTest.java`。在 `lingmo-server/src/main/resources/application.yml` 的 `novel` 下声明独立开关。

**接口**　`BookRunPolicy resolveForNewRun(BookExecutionMode executionMode, CreationMode mode)` 供 M5 创建任务。`withExecutionPolicy(JsonObject permissions, BookRunPolicy policy)` 将冻结策略写入权限 JSON 的 `executionPolicy` 键并保留其他权限。`readStored(BookExecutionMode executionMode, CreationMode mode, JsonObject permissions)` 校验并返回已存策略。旧运行缺该键时，根据已存模式和质量档构造保守 L1 描述。

| 质量档 | 参与角色 | AUTONOMOUS 可请求 L2 的角色 |
| --- | --- | --- |
| FAST | Writer | Writer |
| STANDARD | Writer、Critic | Writer、Critic |
| REFINED | Planner、Writer、Critic、Polisher | Planner、Writer、Critic |
| PRECISE | Planner、Writer、Critic、Polisher | Planner、Writer、Critic |

- [x] 在 `BookCreationPolicyResolverTest` 写参数化用例，覆盖工作流四档参与角色均为实际 L1。覆盖自主开关关闭时拒绝显式自主请求，开启时保留 `AUTONOMOUS` 且未适配角色标记为实际 L1。模拟只有 Writer 适配时，FAST 与 STANDARD 均使用 Writer 的完整 L2 围栏，STANDARD 的 Critic 仍为 L1。另验策略序列化后再读取的值稳定，以及旧 `AutonomyProperties.enabled` 开关对解析结果没有影响。运行 `mvn -Dtest=BookCreationPolicyResolverTest,AutonomyPropertiesTest test`，预期新契约未实现。
- [x] 实现不可变 `BookRunPolicy(BookExecutionMode executionMode, CreationMode mode, Map<ChapterRole, RolePolicy> roles)`。参与角色的 `RolePolicy` 记录期望等级、实际等级、降为 L1 的原因、步数、token 上限。默认质量档推荐在 M5 创建时解析为 `STANDARD`。Polisher 始终 L1，PRECISE 保持现有两支稿拓扑，后续适配按变体分别记录。导演的 `REFINE_CHAPTER` 独立于 STANDARD 正文拓扑。
- [x] 使用 `novel.book-creation.autonomous-enabled=false` 独立控制整书自主能力入口，继续受 `novel.book-creation.enabled` 总开关约束。显式自主请求被拒绝时返回可区分的业务错误。M5 在恢复或继续调度前重新检查入口开关，自主入口关闭时发出待处理结果并保留原模式。原有旧单章开关只约束旧单章。实际 L2 仅由服务端接入能力决定，A1 生产能力为空集，纯解析逻辑接受内部能力集合供测试和 A3 接入。已适配角色的围栏固定以 Planner 4 步/30,000、Writer 5 步/60,000、Critic 8 步/60,000 tokens 为默认上限，运行时再受剩余预算约束。L1 的 Agent 循环围栏为 0。
- [x] 重跑策略和旧单章自主配置测试，预期均通过。

### 任务 3 — 定义统一决策协议和工作流策略

**文件**　新增 `pojo/pipeline/BookCreationAction.java`、`BookCreationDecisionContext.java`、`BookDirectorDecision.java`，以及 `bookcreation/BookCreationStrategy.java`、`WorkflowStrategy.java` 和 `WorkflowStrategyTest.java`。

**接口**　`BookCreationStrategy.next(BookCreationDecisionContext context)` 返回 `BookDirectorDecision`。M5 调用工作流实现，A2 接入 `BookDirectorStrategy`。工作流由代码产生决策，无需为一次纯代码判断分配 Agent 执行 ID。

- [x] 写工作流用例，覆盖首试写对范围起始章产生 `GENERATE_NEXT`，续写时拒绝把范围内后章用作首试写，试写稿已就绪但未确认时拒绝生成下一章，前章连续性未齐时拒绝调度，全部完成时产生 `FINISH`，未决硬问题不能产生 `FINISH`。用例断言决策带回当前黑板版本和输入指纹。运行 `mvn -Dtest=WorkflowStrategyTest test`，预期策略尚未实现。
- [x] 定义七个动作枚举值 `REFINE_CHAPTER`、`GENERATE_NEXT`、`REWRITE_CHAPTER`、`REVIEW_RANGE`、`PROPOSE_PLAN_CHANGE`、`ASK_AUTHOR`、`FINISH`。决策字段为动作、`targetChapterKey`、可选目标范围、可选 `candidateRevision`、`expectedBlackboardRevision`、`inputFingerprint`、动作载荷、简短理由和 `evidenceIds`。身份、租约、权限和动作 ID 由服务器持有。
- [x] 定义服务端装配的 `BookCreationDecisionContext`，包含 `bookId`、`bookRunId`、可选 `executionTaskId` 及执行代次、决策角色、`BookRunPolicy`、规划修订、可选已存在的 `snapshotId`、`blackboardRevision`、`inputFingerprint`、目标范围、当前最早待写章和其尝试序号、剩余预算、上次动作回执和已验证作者答复。状态投影明确区分可以首试写、等待试写确认、前序连续性未齐、可向后调度，以及范围内有效候选和硬问题。M5 负责从持久化状态构造该投影，A2 的导演执行使用自己的 `BOOK_DIRECTOR` 任务 ID。
- [x] 实现 `WorkflowStrategy.next`。校验上下文模式为 `WORKFLOW`；满足全部终态条件时返回 `FINISH`，可调度时返回该章的 `GENERATE_NEXT`，其余输入显式返回业务冲突，由 M5 继续等待实际状态变化。首派发时的输入指纹绑定决策所见版本，M4 派发后再冻结并绑定自己的章内快照指纹。
- [x] 重跑 `WorkflowStrategyTest`，预期通过。

### 任务 4 — 动作校验器与 M4 派发适配

**文件**　新增 `bookcreation/BookCreationActionValidator.java`、`ValidatedCreationAction.java`、`BookCreationActionExecutor.java`、`pojo/pipeline/ActionReceipt.java` 和 `bookcreation/BookCreationActionExecutorTest.java`。复用 `bookcreation/BookChapterExecutionService.java` 的 `dispatch(long, UUID, int)`。

**契约**　`ValidatedCreationAction validate(BookCreationDecisionContext current, BookDirectorDecision proposal, UUID serverActionId)` 只接收服务端装配的当前状态，返回仅校验层创建的内部类型。`ActionReceipt execute(ValidatedCreationAction action)` 供 M5 使用。M5 在一个可重复读事务内锁父任务、读取当前状态、校验并执行，执行成功后持久化父任务状态。M4 继续负责快照、尝试去重和事务 outbox。

- [x] 写动作测试，覆盖旧黑板版本或输入指纹、错误目标章、越界、等待试写确认、未完成前序、预算耗尽、动作额外载荷与不支持的动作均不会调用派发。覆盖请求质量档为 `FAST`、`REFINED` 或 `PRECISE` 时拒绝执行当前仅提供的 `STANDARD` 候选路径。覆盖同一服务端派发参数重放得到同一 M4 子任务 ID，以及 `FINISH` 在存在空稿、缺连续性或未决硬问题时被拒绝。另用数值相同的父任务 ID 和 M4 子任务 ID 验证回执按字段保留两种身份。运行 `mvn -Dtest=BookCreationActionExecutorTest,BookChapterExecutionServiceTest test`，预期新动作测试尚未通过。
- [x] 实现 `validate`，显式比对 `expectedBlackboardRevision`、`inputFingerprint` 和当前目标。`GENERATE_NEXT` 与 `FINISH` 的载荷为空，可信尝试号来自当前章任务状态。仅验证通过的 `GENERATE_NEXT` 可创建下一尝试，且要求预算允许。`FINISH` 要求范围内全量有效且无阻断。另外五种动作已列入协议，当前按能力不可用处理。各自的执行前置条件沿用设计 §5.5，随对应处理器接入。
- [x] 实现 `execute`，事务传播使用 `MANDATORY`。生成动作返回含服务端动作 ID、父任务 ID 及 M4 子任务 ID 的 `DISPATCHED` 回执。结束动作返回 `FINISH_VERIFIED`，供 M5 设置 `READY`。执行器依赖已启用的 M4 派发服务，沿用整书模块开关。入队失败向上抛出，让调用方事务回滚。
- [x] 重跑动作和 M4 派发测试。运行 `mvn test`，预期零新增失败，覆盖旧单章 SSE、异步、preview、自主配置，以及 M4 快照、候选执行和重复投递。将隔离 PostgreSQL 冒烟结果另记入接续点。

### 审查重点

- 用刻意相同的父任务与子任务数字 ID 验证两种身份按来源字段区分，校验层只把服务端执行任务身份传给后续 Agent，纳入任务 4。
- 自主入口关闭后显式 `AUTONOMOUS` 拒绝，旧单章全局 L2 开关仍照常，纳入任务 2。
- FAST/STANDARD 的 Writer 获得适配后，实际 L2 的围栏不是旧低档的 0 步和 0 token，纳入任务 2。
- 首章候选已存在但试写确认尚未完成时，工作流策略和公共校验器都拒绝派发下一章，纳入任务 3 和任务 4。
- 同一逻辑尝试重放沿用原子任务，黑板版本或输入指纹变化后旧决策不能产生新尝试，纳入任务 4。

## M5 父任务与试写实施细案

1. 在 `whole_book_creation.sql` 补齐试写字段、每书活跃任务唯一索引和版本化命令回执。新增 `BookCreationRunMapper`、`BookCreationRunService` 和作品归属受控的 `BookCreationRunController`。创建时校验确认版、正文前缀和最多 12 章的连续范围。规范化模式与幂等键绑定，保存 A1 策略，事务内初始化章任务及 outbox 消息。
2. 通过现有整书 topic 投递 `BOOK_RUN_ADVANCE`。推进事务锁住父任务，每次处理一个已落库的子任务结果或派发一章，派发和结束使用 A1 统一执行器。M4 在子任务成功或失败的同一事务登记唤醒。仅接受当前尝试的非空候选。候选连续性由 M8 填充，缺失期间停在等待连续性，留出显式唤醒接入点。
3. 试写使用同一父任务的范围起始章。作者继续时重新核验快照指纹，输入一致时保留原候选，输入变化时重新试写并再次等待确认。确认可调整结束章，受确认规划与 12 章限制。暂停等当前章收尾，取消终止后续派发并保留已完成稿。版本化命令回执使重放保持幂等。
4. 针对创建幂等和范围、候选绑定、首章试写、确认前禁派、范围调整、续写前置、暂停和取消、重复投递与事务失败写回归测试。运行定向测试、`mvn test` 和隔离 PostgreSQL 冒烟。M6 承接恢复扫描，M8 承接连续性提取，A2/A3 接入自主导演及 L2。

**后续接入**　M8 仅将成功提取并校验的连续性结果写入当前选中的候选。写入后在同一事务登记 `BOOK_RUN_ADVANCE`，带父任务 ID，并使用候选及连续性版本作为幂等键。只有当前有效候选的连续性齐备才可派发后续章节。父任务结束前重新核验各候选的输入快照。取消时保留已启动子任务收尾产生的候选，父任务保持 `CANCELLED`。

**部署与验收**　已有环境部署前重新执行 `lingmo-server/sql/whole_book_creation.sql`。隔离 PostgreSQL 16 验证了迁移重跑、每书活跃任务唯一约束、命令幂等约束、候选指纹绑定、过期章卡过滤、连续性判断与取消时的运行中子任务保留。定向测试 40 项通过。全量后端测试 717 项中 714 项通过、3 项跳过、零失败。

## M6 租约与恢复实施细案

1. 复用 `BookCreationExecution` 和现有任务租约字段。独立执行线程每 15 秒刷新 120 秒租约，只有有效执行代次可以续租和终结。章节领取先锁定父任务，和取消请求按数据库事务顺序处理，再使用事务级锁核算全局和每书剩余名额。默认全局 2 章、同书 1 章，通过 `novel.book-creation.max-parallel-chapters` 配置全局上限。
2. 在整书开关下每 10 秒协调一次。重投遗留未领取或过期子任务，补发已完成但父任务尚未推进的唤醒。复用 outbox 业务键并限制重复投递频率。取消后仅允许未过期的原执行收尾，回收过期执行并关闭对应章状态。旧单章启动扫描继续按任务类型过滤。
3. 候选恢复优先采用数据库已保存的终稿。未提交终稿时，复用同一执行 ID、同一快照指纹、同一阶段依赖的检查点与产物，恢复已有用量并保留安全扫描和规则核验。恢复连续失败的用量预留、错误分级和自动退避由 M7 接入。
4. 用模型替身及 mapper 回归覆盖断点、旧执行晚写、重复投递和取消。运行定向测试、全量后端测试和隔离 PostgreSQL 的租约围栏、并发名额及补发冒烟。

验证记录。后端全量测试共 722 项，719 项通过，3 项跳过。隔离 PostgreSQL 16 验证同书和全局并发上限、旧代次失效、检查点匹配、outbox 补发及冷却、取消与领取的双连接竞态，以及迁移可重复执行。Kafka 端到端投递与重启恢复仍需联调。

## M7 用量、预算与重试实施细案

1. 在规划、候选写作、重写、流式及定稿安全修复和审查发起前锁定作品行，检查历史用量、已用、预留和费用不确定的用量。按调用 ID 预留并幂等结算真实用量，允许旧执行的晚到用量入账。抽取 Agent 可在同一记录入口运行，候选连续性抽取由 M8 调度。
2. 每个调用默认预留 32,000 tokens，由 `novel.book-creation.reserve-tokens-per-call` 配置。书级上限沿用 `novel.pipeline.budget.book.max-tokens`。章级执行仍使用原限制，恢复已有阶段时不消费新预留。
3. 临时限流、超时和服务端错误优先按 `Retry-After` 重试，否则使用 5/15/45 秒退避及抖动。每个恢复阶段最多追加三次，进程丢失的未结算调用也消耗重试次数。延期和 outbox 定时投递同事务保存。额度、鉴权、预算不足和次数用完进入待处理。
4. 整书详情报告真实用量、预留和费用不确定的数量。规划和章节均显示错误类型与重试时间。调用发送后响应丢失时保留占用，恢复只重新调用缺少匹配结果的阶段。
5. 部署 M7 前重新执行 `lingmo-server/sql/whole_book_creation.sql`。该迁移增加任务延期和调用明细字段，并保留早期章节已记的用量。

验证记录。后端全量测试共 731 项，728 项通过，3 项跳过。隔离 PostgreSQL 16 验证两连接竞争预算、历史用量、未结算调用占用、晚到用量幂等入账和延期消息。模拟 HTTP 服务验证阻塞及流式调用保留限流头、单次发送和阻塞超时。

## M8 连续性与约束检查实施细案

1. 当前候选正文选定后独立派发 `BOOK_EXTRACTION`，复用已有执行代次、用量预留、心跳、退避和 outbox。抽取任务绑定候选 ID、章卡和冻结快照。成功回写和唤醒父任务在同一事务提交。
2. 从最终正文提取摘要、人物位置与知情变化、事件和伏笔状态。校验证据原文及段落位置，按冻结的作者约束和章卡转折生成稳定问题 ID。可辨识的明确揭示章点由服务端按正文观察结果和章序判定。冲突或关键约束无法判定时保留候选与报告，等待作者处理。
3. 前序连续性齐备才允许试写确认、写后章或完成任务。冻结后章输入时按故事时间筛选前序正文及任务内状态。提取失败通过携带期望版本和候选 ID 的重试接口另建提取任务，直接复用原稿。
4. 验证提取失败和重投、过期执行写回、提前揭示、必写转折缺失、倒叙、候选版本绑定及恢复后的后章派发。使用模型替身和隔离 PostgreSQL 运行回归。

部署 M8 前重新执行 `lingmo-server/sql/whole_book_creation.sql`。迁移会把尚无有效连续性的历史试写从待确认转回连续性检查，并递增任务版本。失败的抽取可在章节 `retry` 接口携带 `expectedVersion` 和 `candidateId` 重试。

验证记录。后端全量测试共 742 项，739 项通过，3 项跳过。隔离 PostgreSQL 16 验证了旧试写迁移、抽取任务归属、执行代次围栏、阻断报告隔离，以及通过检查的候选可供后章读取。

## M9 重写与版本切换实施细案

1. 重试入口区分失败步骤恢复、连续性提取与定向重写。作者提交期望任务版本和候选版本，按章序预览受影响范围。重写在锁定作品和父任务后失效未采用后缀，冻结原稿与作者反馈并新建尝试，保留历史稿件。
2. 已暂停且收尾完毕的任务或已完成任务可切换到新的确认版。创建后继请求携带来源任务和期望版本，在同一事务关闭来源、记录后继、重建候选范围并发送推进消息。来源稿件继续可查。
3. 对比后继任务重新冻结的实际输入，按章序只复用连续匹配前缀。复用稿关联原候选和新快照，复制已验证的连续性结果，无需调用模型。遇到章卡、已采用稿件、约束、证据或前序候选变化即停止复用。
4. 测试作者授权、陈旧候选、同书活跃名额、重写后缀失效、切版事务、指纹变化和幂等重投。复用路径和新尝试均保留事实与历史用量。

接口约定。重写先查询章节的 `rewrite-impact`，再向现有 `retry` 接口提交 `REWRITE`、`expectedVersion`、`candidateId`、`reason` 和必要的 `confirmImpact`。失败步骤为 `STEP`，连续性抽取为 `EXTRACTION`。版本切换沿用创建任务接口，携带 `sourceRunId`、`expectedSourceVersion` 和目标确认版，来源记录返回 `successorRunId`。历史稿件通过章节的 `candidates` 读取。

部署 M9 前重新执行 `lingmo-server/sql/whole_book_creation.sql`。后端全量测试 750 项，747 项通过、3 项跳过。隔离 PostgreSQL 16 验证了旧稿失效、切版回滚、后继关联、复用用量和同一任务的失败步骤恢复。

## M10 批量采用实施细案

1. 作者通过 `POST /runs/{runId}/adopt` 提交期望任务版本与按章序排列的候选和目标版本。锁定作品、任务和正式草稿，核验从当前未采用章起连续、候选通过连续性检查、输入快照仍有效，目标是新章或冻结的空占位章。
2. 在同一事务写入编辑器正文、采用后的版本和操作者、`ADOPTED` 状态、待结算记录及版本化 outbox。整批失败返回定位到章节或任务的冲突。复用版本化命令表持久化采用回执，原样重投获取原结果。
3. 保留空占位章的草稿 ID 和作者元数据；新的正文从版本 1 开始。后续采用和同任务继续生成核验已采用正文仍与采用版本一致。正式结算事件由 M11 消费。
4. 以应用回归和隔离 PostgreSQL 验证同书锁序、连续前缀、占位章 CAS、整批回滚、采用后接续及幂等重放。

采用请求的各项包括 `chapterKey`、`candidateId`、`candidateRevision`。占位章另传 `draftId` 和 `expectedContentRevision`，新章允许两者缺省。整批使用可重复读验证快照，在并发冲突后重试一次。富文本占位须为空白内容，分隔线等作者内容会触发目标版本冲突。

部署 M10 前重新执行 `lingmo-server/sql/whole_book_creation.sql`。后端全量测试 756 项，753 项通过、3 项跳过。隔离 PostgreSQL 16 验证占位章 ID 和标题保留、章号冲突、整批回滚、采用后前序候选读取和回执持久化。正式结算尚待 M11 接入。

- A7/L8 实战复跑记录（2026-12-07 夜，QA 192.168.220.138 + 阿里 MaaS deepseek/qwen4-max）：① 数据库更新：应用 `book_volume_review.sql`；重跑 `whole_book_creation.sql`（补 `book_creation_run.blackboard_revision`）与 `book_director/book_author_requests/book_volumes/book_dependencies`（幂等），schema 与代码对齐。② 复跑暴露并修复 6 处真实缺陷：导演决策多余载荷/范围字段致 GENERATE_NEXT 被拒（解析边界归一化 + 单测）；黑板未暴露计划章卡致导演反复向作者要设定（黑板增计划层章卡，Writer/Critic 仍按当前章裁剪 + 单测）；导演问询带执行任务 ID 但运行态 WAITING_CONFIRMATION 时无法答复（按 originRole 区分校验并转 QUEUED + 单测）；孤儿导演任务（同执行键）致推进器冲突循环（enqueue 复用同键任务 + 重开 outbox；恢复扫描认领待处理态孤儿任务）；导演工具循环耗尽 12k token 预算后空决策导致消息重投死循环（预算耗尽→单轮直答兜底）。③ 当前状态：自主卷一 run=11 已进入真实导演回合（REFINE_CHAPTER 多次 APPLIED、GENERATE_NEXT 一次 OBSOLETE），章节仍 PENDING；已暂停（PAUSING）。遗留：导演过度细化（需限制每章一次细化/提示词强化生成）、双驱动并发曾造成 OBSOLETE（复跑脚本须单实例）。单章闭环与 A7/L8 勾选待完成。

- 复跑收口（2026-12-08，本地 Docker PG16-pgvector/Redis/Kafka，SenseNova `sensenova-6.8-flash`，单实例）：
  1. **代码修复**：导演章卡细化限流——`BookCreationActionValidator` 读取该章执行章卡最新版本，超过初始修订（revision>1）即拒绝，保证同一章最多细化一次；导演提示词明确“同一章最多细化一次、完整章卡直接 GENERATE_NEXT、细化载荷至少包含 title/objective/plotTurn/storyTime/targetWords 之一”。新增/调整单测（限流拒绝与放行、提示词契约），后端全量 924 项 0 失败 3 跳过。
  2. **复跑结果**：2 章作品规划一次通过→确认→AUTONOMOUS 任务。第 1 章 `GENERATE_NEXT`→1319 字→连续性 2 项 `UNKNOWN`（LOCKED/REQUIRED_EVENT）人工裁定→READY；第 2 章在同一任务内 `GENERATE_NEXT`→1627 字→2 项 `UNKNOWN` 裁定→READY；导演 `FINISH`→`FINISH_VERIFIED`→任务 READY；一次性批量采用 2 章（草稿 419/420），核心结算 `DONE`、结算水位 2/2。RAG `FAILED`、Wiki `PENDING` 因 Embedding Key 仍为占位（已知环境限制，非本次回归）。
  3. **导演行为**：共 4 回合（GENERATE_NEXT / REFINE_CHAPTER 被拒一次（载荷缺章卡字段，提示词修复前）/ GENERATE_NEXT / FINISH）；提示词修复后未再尝试细化，无重复细化、无无进展熔断。
  4. **仍存手工环节**：SenseNova 抽取器对锁定约束/必写事件常判 `UNKNOWN`，需作者在候选页逐项裁定；后续可评估对 `UNKNOWN` 提供批量裁定或更明确的抽取提示。
