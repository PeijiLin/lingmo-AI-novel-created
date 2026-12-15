# 第二期：上下文工程实施设计（P1–P3 分阶段）

日期：2026-12-15 · 状态：待批准 · 上位提案：`2026-12-14-context-engineering-design.md`
基线盘点：`_superpowers/evidence/context-engineering/baseline-inventory.md`（2026-12-15 子代理盘点结论摘录于本文件 §2）

## 1. 意图

一期（断点续写）解决「卡住不重来」；二期解决提案点名的上下文症结：四 Agent + 三 L2 Gateway 共 11 处手写 prompt 拼接、同一书级上下文逐字重复拼装、整书路径无总预算、排序不稳定吃不到前缀缓存、调用内容不可审计。本期把「每次调用给模型什么」收敛为分层（L0 契约/L1 书级/L2 章节/L3 调用层）、可声明（Profile）、可计量（token 估算 + manifest）、可复现（golden 逐字回归）的装配流水线。

## 2. 现状基线（盘点确认）

- **11 个拼装点**：Writer/Critic/Planner/Polisher 的 `build*Prompt` + Writer/Critic/Planner 三 L2 Gateway 的 `systemPrompt/taskPrompt` 相对应拼装，共用同一组五字段（世界观/人设/摘要/伏笔/风格）各自手写一份；Critic 内部 `buildFactualBase` 与 `buildUserPrompt` 后半段是同一事实块的两次复制。
- **工作台路径**：`ContextAssemblyService` 有 8000 字符预算与 `trimToBudget`（三份），但口径不含 outline、证据、记忆、system 规则块；wiki 页块可突破上限原样保留。
- **整书候选路径完全绕过预算**：`BookCreationSnapshot.writer()/critic()/plannerContext()` 直接构造 Context，零 trim；角色简报只有生死/位置/物品且无位置角色被丢弃，人设字段缺失；冻结 wiki 全量正典页从不进 prompt（仅证据子集经 frozenEvidence 首块进入）。
- **基础设施缺位**：无 PromptAssembler/ContextSection/manifest；`ChapterBudget` 是 token+墙钟执行预算，不可复用为字符预算；`creation_stage_artifact`（JSONB + `input_fingerprint` 列已存在）可存 manifest 而无需 DDL；`BookCreationSnapshot.fingerprint`（键序无关 SHA-256）可做 contentHash；`PromptTexts/ModelCallRecorder` 可做最终 prompt 校验（Writer 流式当前未覆盖）。
- **记忆**：仅工作台 Writer 挂 `MessageWindowChatMemory(10)`，头部裁剪破坏前缀缓存，且与显式上下文重复。

## 3. 方案比较

| 方案 | 做法 | 取舍 |
|---|---|---|
| **A（选定）分阶段装配** | P1 内核+三 L1 Agent 逐字接入+manifest 旁路；P2 双路径统一预算+目录化+L2 Gateway 接入；P3 语义压缩+缓存度量。每阶段独立测试门禁 | 风险可控、每阶段可回退；P2 改变 prompt 内容的节奏最慢 |
| B 一次性全量替换 | 一次性建装配器并替换 11 拼装点 + 统一预算 + 目录化 | 快但 golden 不变与改内容两件事混在一起，回归定位困难，违背本仓小步风格 |
| C 只做可观测 | 只加 manifest 与排序稳定，不建装配器 | 收益最小（不省 token），11 处复制不收敛，治标 |

选 A：先证明「装配器输出与旧拼接逐字一致」再改内容，与一期开关式双跑哲学一致。

## 4. 设计（锁定决策）

### 4.1 装配内核（新包 `agent/context`，与 Agent 同层便于既有测试构造）

- `ContextLayer`：L0_CONTRACT / L1_BOOK / L2_CHAPTER / L3_CALL。
- `PromptSection`：`id, layer, role(REQUIRED/OPTIONAL/COMPRESSIBLE), priority, text`（渲染在调用方完成，装配器只排序/计量/裁剪）；类与方法带简单注释。
- `PromptAssembler`：`assemble(List<PromptSection> sections, PromptBudget budget)` → `AssembledPrompt(system, user, manifest)`。按 layer 顺序拼 system（L0+L1+L2 稳定前缀）与 user（L3 尾部）；**P1 不做裁剪**（只计量，`trimmed=false`），保证逐字不变；P2 启用按层配额的裁剪策略。
- `TokenEstimator`：token 估算 = ceil(字符数 × 0.9)（提案 §3.1 口径，估算仅用于预算与 manifest，不冒充真实计费）。
- `PromptManifest` / `SectionStat`：section 的 id/layer/hash/chars/tokens/trimmed + systemHash + promptVersion 常量（`v2-p1` 起，变更必须升版本并显式更新 golden）。

### 4.2 开关与双路径

- 部署开关 `novel.pipeline.context-assembler.enabled`（默认 **false**），经各 Agent 新构造器注入 `PromptAssembler`（旧构造器委托 null=旧路径，与一期 `WriterAgent` 短超时构造器同模式）；保留旧 `build*Prompt` 方法逐字不变作为关闭路径。
- 开关开但装配器缺位（null）时回退旧路径并记 WARN（离线装配不炸）。
- 工作台请求级覆盖本期不做（Agent 签名不带 features），部署值即灰度开关。

### 4.3 Manifest 落盘（无 DDL）

- `StageCode` 新增 `CONTEXT`；`StageArtifactStore.saveManifest(taskId, agent, round, manifest)` 以 JSONB 存入 `creation_stage_artifact`，`inputFingerprint=systemHash`；失败静默（旁路观测，绝不阻断生成）。
- 传递通道：`WriterContext/CriticContext/PlannerContext` 各加 transient 字段 `promptManifest`，Agent 装配后回填；pipeline 调用点（`WriterCriticLoop`/`PlanningStage`/`ModeOrchestrator` FAST/`CandidateRoundRunner`）在 Agent 调用后若字段非空则落盘。L2 Gateway 与 Polisher 的 manifest 推迟到 P2（其调用点无现成 Context 挂载）。

### 4.4 P1 顺带项：Writer 记忆

- 装配器开关开时不挂 `MessageChatMemoryAdvisor`（双客户端 + 用户自配重建三处同口径），关时维持现状。理由：提案 §5.3，显式上下文已携带连续性，记忆窗口头部裁剪破坏前缀缓存。单测断言双路径行为（开：conversationId 参数失效但不报错；关：现状）。

### 4.5 P2（统一预算，改内容，逐项开关）

- Section 级预算：L0 800 / L1 3500 / L2 3000 token 估算配额（提案 §3.1）；裁剪优先级：OPTIONAL 先 DROP → COMPRESSIBLE 截尾保尾 → REQUIRED 永不裁；永不压缩清单（提案 §3.3）进单测。
- 双路径统一：`ContextAssemblyService.trimToBudget` 升级为装配器预算回调（计量纳入 outline/evidence/system）；`BookCreationSnapshot` 三入口接入同一预算，冻结期在 `characterPrompt` 补角色卡投影（性格/背景/目标，来自冻结角色卡而非实时账本）并停止丢弃无位置角色（渲染「位置：未定」）。
- 正典目录化（提案 §3.2-2，最大省 token 刀）：工作台 wiki 页块改为「标题 + 一行摘要 + id」的目录 section，正文靠既有 RAG 检索按需取；独立开关 `novel.pipeline.features.wikiCatalog`（默认关）。Critic 可见性保持（profile 中 Critic 保留目录 + 证据段口径不变）。
- 三 L2 Gateway 与 Polisher 接入装配器（含各自 manifest 挂载点），Polisher 扩参为可空 context（缺位走旧签名）。

### 4.6 P3（语义压缩与度量，需质量门禁）

- 生成式压缩/按需扩召回、摘要树默认策略评估：仅在预算硬顶时触发，单独开关；实施前需人工抽检基线（Critic 通过率/规则违规率不回退）。
- 缓存度量：透出 `cache_hit_tokens` 时记入 manifest，否则以 systemHash + 前缀长度估算；provider 透出字段未核实前只做估算口径。

### 4.7 不变项

- 可见性矩阵（提案 §2.3）逐字保持：Writer 不含伏笔排期；事实块文案守既有契约测试（`CriticPromptConsistencyTest` 规则逐字、`RagAdvisorFactoryTest` 边界三要素、`ContextAssemblyServiceTest` 字段格式）——P1 逐字不变即自动满足，P2 改文案处必须同步更新并在提交说明中标注。
- 生成拓扑、安全门、预算守卫不改；不引入新框架/依赖。

## 5. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 装配器与旧拼接排序/空白有细微差异 | P1 golden 逐字快照（同一 Context 输入，旧法与装配法输出全等断言），不一致即不切换默认 |
| 开关双路径长期分叉 | 每阶段结束评估旧路径删除时机；P2 结束前旧 build*Prompt 保留可回退 |
| manifest 写失败影响主链路 | StageArtifactStore 既有静默语义，manifest 保存再包一层 try/catch |
| 目录化漏设定（P2） | 独立开关默认关 + RAG 兜底 + Critic 可见性测试 |
| 关记忆影响连贯（P1） | 仅随装配开关开时生效；golden 对比人工抽检后才考虑默认开 |

## 6. 验收

- 每阶段：相关单测 RED→GREEN + `mvn test` 全量绿（基线 1508）+ 内置浏览器冒烟（前端零改动时仅验证工作台加载）。
- P1 完成判据：装配器开时 Writer/Critic/Planner 输出与旧法逐字一致（golden）；manifest 每 L1 调用一行落 CONTEXT 产物；开关关行为与现状一致。
- P2 完成判据：双路径同预算；超长世界观构造下各层不超配额且永不压缩项完整；角色简报含人设；Writer prompt 不含排期字段。
- P3 完成判据：压缩触发可审计（manifest trimmed 记录）；质量指标不回退（需真跑采样，本期只落机制与开关，默认关）。

## 7. 留给实施者的决定

- `PromptSection` 用 record 还是类（建议 record，因不可变）。
- golden 快照存放形式（测试内联期望字符串 vs 测试资源文件，建议资源文件便于 diff）。
- manifest round 编号口径（建议：Writer=写作轮次、Critic=评审轮次、Planner=1，与既有产物轮次对齐）。
