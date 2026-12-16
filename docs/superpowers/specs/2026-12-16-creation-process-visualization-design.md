# 创作过程可视化设计（方案 B：前端为主 + 后端增量）

- 日期：2026-12-16（v4：记录「编辑器保持 Tiptap」决策，见 §12）
- 分支：`feat/ui-ux-optimization`（与 UI 优化 13 任务计划并行立项，实施时另开分支）
- 状态：草案，待审批；审批前不写产品代码
- 参考：shadcn-vue AI Elements（Plan / Chain of Thought / Reasoning / Tool / Inline Citation）
- 依据：前后端代码审计，结论附文件行号

## 1. 意图与为什么

当前「创作过程」只可见**阶段骨架**（四段墨线 + 轮次）与**六维结果分**。作者知道「审校 3.5 分」，看不到「依据哪句、建议怎么改」；也看不到「AI 查了哪条设定」。平台承诺是**可信**的多智能体协同——不可解释的过程只能被信任或怀疑，不能被检验。

本轮目标：把已采集但被丢弃的过程数据展示出来，并把「AI 依据」做成可回指的引用。

## 2. 现状证据（已核实，含 v1 的四处更正）

### 2.1 两条独立的轨迹来源（v1 只看到一条）

| 来源 | 覆盖范围 | 现状 |
|---|---|---|
| **实时 `agent` SSE 事件** | 仅单章同步 `/pipeline` 流 | `AgentEvent` 七类 kind（`pojo/pipeline/AgentEvent.java:32-38`），`ProgressEmitter.emitAgent`（:180-186），发射点 `AgentRuntime.java:210,427,433,442,450` |
| **持久化运行活动 API** | 整书任务（主流程） | `GET /books/{bookId}/creation/runs/{runId}/activity`，kinds `STAGE/TOOL/DECISION/SETTLEMENT/CANON`（`bookcreation/BookRunActivityService.java:118-162`）；`WholeBookRunPanel.vue` 已轮询该接口 |

**关键事实（v1 错误）**：整书章执行走 `ProgressEmitter.discarding()`（`CreationPipelineService.java:349`、`PipelineEntry.java:153`），**不产生任何 agent 事件**。因此整书流程的轨迹只能来自持久化活动 API，不能来自 SSE。

### 2.2 agent 事件的实际载荷比协议声明的窄（v1 高估）

| kind | 协议声明 | 实际发射 |
|---|---|---|
| `STEP` | RUNNING→DONE/FAILED | **只发 `RUNNING`**（`AgentRuntime.java:131`）与 `BUDGET:{reason}`（:363）；DONE/FAILED 仅写 `novel_agent_step` 账本，**不发事件** |
| `TOOL_CALL` | 含 args + reason | 仅 `{args}`（:435） |
| `TOOL_RESULT` | 含回执摘要 | 仅 `{mode: executed\|replayed}` + `ok`（:444），无失败原因 |
| `HYPOTHESIS` | Critic 质疑假设 | 工厂存在（`AgentEvent.java:103`），**从未发射** |
| `CITATION_CHECK` | 引文校验 | 工厂存在（:114），**从未发射** |
| `ASK_HUMAN` | 人工卡点 | 仅 `AgentRuntime.java:210`；整书路径因 discarding 发射器不可达 |
| `FINISH_REPORT` | 收口 | 仅 `{ok, deliverable\|violations}`（:448-455） |

### 2.3 前端丢弃 agent 事件

`sse.ts` 只识别 `stage`/`content`，其余归 `raw`（`utils/sse.ts:83-100`）；`sseReducer.ts` 只处理二者（:47-80）。`lingmo-web/src` 全仓 grep `TOOL_CALL|HYPOTHESIS|CITATION_CHECK|FINISH_REPORT|'agent'` **零命中**。

### 2.4 审校理由被 UI 丢弃（投入产出比最高处）

后端 `ReviewDigest` 完整保留 `Issue` 列表，含 `severity`/`type`/`evidence`/`problem`/`suggestion`，不截断（`pojo/pipeline/ReviewDigest.java:52-55`）。
前端 `ReviewInk.vue:57-66` 只渲染前 4 条，且只显示 `severity` + `problem`——`evidence` 与 `suggestion` 全丢。

### 2.5 两套 issue 模型并存（v1 混用了词汇）

| 场景 | 模型 | 字段 | 严重度 |
|---|---|---|---|
| 单章审校 | `Issue`（`pojo/pipeline/Issue.java`） | `evidence` / `problem` / `suggestion` | `HIGH` / `MEDIUM` / `LOW` |
| 整书卷审 | `BookVolumeReviewVo` 内嵌 issue（`pojo/vo/BookVolumeReviewVo.java:19`） | `quote` / `quoteVerified` / `description`（**无 suggestion**） | `blocking` / `warning` / `info` |

v1 §9 写的「blocking 默认展开」属整书词汇，单章不适用。

### 2.6 引文标记不在正文里（v1 结论对，但原因写错）

`[wiki:id]` 只作为注入模型的上下文标记（`worldstate/ContextAssemblyService.java:270`、`service/wiki/impl/WikiPageServiceImpl.java:342`），Writer 提示词无引用输出要求。
**更正**：`DraftStreamSanitizer` 只拦截跨 chunk 的 `<!--...-->`（`utils/DraftStreamSanitizer.java:15,41-42`），`[wiki:id]` 本来就透传，**无需放宽**。v1 此处错误。

### 2.7 正文是 Tiptap JSON（v1 低估了引用渲染成本）

章节正文经 `sanitizeTiptapContent` 载入编辑器（`CreatorView.vue:113`），流式预览由 `textToTiptapDoc` 生成。可点击的内联引用必须是 **Tiptap mark/node**（含 parse/serialize 规则、点击处理、编辑往返保真），不能是 `components/base` 里的普通组件。

### 2.8 计划数据不在 director composable 里

`useBookDirector` 加载 `run`/`decisions`/`requests`/`proposals`/`cards`，**不含 volumes**（`composables/useBookDirector.ts:93-102`）。卷/章计划在 `BookPlanVo.content.volumes`（`api/wholeBook.ts:30-63`），需按 `planId` 另行拉取；`WholeBookRunPanel.vue` 已有 `planMatches` 判断「规划已派生新版本，本任务基于旧确认版」的先例。

### 2.9 正文格式现状：格式能力齐全，但入口被清洗函数拦掉

编辑器本身**能渲染格式**：`DraftPaper.vue:120-124` 注册 StarterKit，工具栏已有加粗/斜体/删除线/小节/引文/分隔线（`DraftPaper.vue:364-369`）。

但 Markdown 标记在四处被**主动剥除**（P0 会移除其中「前端流式」这一处，见 6.7）：

| 层 | 位置 | 行为 |
|---|---|---|
| 前端流式 | `sseReducer.ts:86` → `sanitizeDraftText` | 逐次累计后剥 `#{1,6} `、`**粗体**`、`*斜体*` |
| 前端载入/阅读 | `CreatorView.vue:113,321`、`ReaderView.vue:204` | 同一函数（共用一套规则） |
| 后端保存 | `CreateBookServiceImpl.java:199-201` | 递归对每个字符串调 `DraftTextSanitizer.clean` |
| 后端阅读 | `ChapterText.plainText` → `DraftTextSanitizer.clean`（`utils/ChapterText.java:47`） | 先拍平 Tiptap JSON 为纯文本，再剥 |

前端 `sanitizeDraftText`（`utils/draftText.ts:52-54`）与后端 `DraftTextSanitizer`（`utils/DraftTextSanitizer.java:17-21,53-73`）是**两套重复实现**，规则一致但各自独立维护——这是本次改造的主要分叉风险。

两条既有约束会直接影响方案：

1. **标题行特例**：剥掉 `#` 后若命中章节标题正则，整行直接丢弃（`draftText.ts:54`、`DraftTextSanitizer.java:61-63`），因为章节标题在 Outline 单独存。格式解析必须在这条规则**之后**执行，否则正文会多出一个重复标题。
2. **发布入库是纯文本**：发布时以 `publication.text()` 写入 `book_content`（`BookInfoServiceImpl.java:597`），阅读端按纯文本渲染（`ReaderView.vue:204`）。所以编辑器里的格式**不会传到读者端**，只会退化为同字数的纯文本——这不是 bug，是现有契约。

另有一条**路径不一致**：整书采纳章由后端 `BookAdoptionService.document()` 按行拼段落（`bookcreation/BookAdoptionService.java:243-246`），不经任何 Markdown 解析；单章主动生成走前端 `textToTiptapDoc`。若只改前端，两条创作入口的格式行为会不同。

## 3. 目标 / 非目标 / 反目标

### 目标

1. **审校理由可展开**：每条 issue 展开看 依据 → 问题 → 建议（单章 `Issue` 模型）。
2. **步骤轨迹可见**：单章流实时步骤 + 整书运行持久化活动，两条来源统一为同一视图。
3. **计划-进度对照**：卷/章计划 vs 实际章状态，标明对比的是哪个计划版本；卡点可见。
4. **引文可回指**：正文内联角标可点开看 wiki 页；校验未通过的引用显式标出。
5. **正文最小格式成型**：模型输出的 `## 小节` / `**强调**` / `> 引文` / `---` 在稿纸里成为真实格式，不再是字面符号；纯文本出口（阅读端、字数、定稿事件、RAG）保持无标记。
6. 全部达到既有可达性口径（播报、`role="alert"`、reduced-motion、只用既有 tokens）。

### 非目标

- 不做通用 agent 调试台（Terminal / Stack Trace / Test Results / File Tree）。
- 不做 checkpoint 回滚（后端无回滚 API）。
- 不展示模型原始思维链 token（provider 与 Spring AI 版本均不保证透出）。
- 不改 `PipelineScroll` 的四段语义（新轨迹是其下钻层）。
- 不替换 `ReviewInk`，只扩展。

### 反目标

- 过程信息做成需要一直盯着的实时噪音（轨迹默认折叠）。
- 伪造进度/推理文本填充空态。
- 让「AI 思考」视觉上压过作者正文；引入第二强调色。
- 工具/引用失败被静默吞掉（可信性底线）。

## 4. 约束

- 整书主流程无 SSE agent 事件（discarding 发射器），轨迹必须兼容持久化活动 API。
- 后端 `AutonomyProperties.enabled` 默认 false，`AgentRuntime` 目前仅 Critic 走 L2——单章实时轨迹默认不产生，UI 必须优雅退化。
- 事件协议不新增事件名，只复用 `agent` 通道 + `kind`（沿用 `AgentEvent` 注释既定决策）。
- 老后端 + 新前端、新前端 + 老数据都必须不报错。
- 样式只经 tokens；新组件放 `components/base/`，沿用墨语命名。
- 只在用户明确说「提交」时 commit。

## 5. 方案比较（已决策）

| 方案 | 内容 | 取舍 | 结论 |
|---|---|---|---|
| A 纯前端 | 审校理由展开 + 计划-进度 | 立刻可做；看不到 AI 步骤与引用依据 | 未选（作为 B 首期） |
| **B 前端为主 + 后端增量** | A + 消费 agent 事件 + 持久化活动 + 引文协议 | 覆盖「步骤可见 + 依据可回指」；协议复用，但需小后端增量与 Tiptap 扩展 | **选定（用户 2026-12-16）** |
| C 全面对齐 AI Elements | Tool/Subagent/Checkpoint/Terminal 全套 | 工程量大，多数与创作无关 | 不选 |

## 6. 设计

### 6.1 信息架构：三层下钻

```
第一层 阶段卷轴（已有 PipelineScroll）        —— 四段墨线 + 回锋轮次 + 断笔/墨尽
   ↓ 展开
第二层 步骤轨迹（新 InkTrace）                —— 单章：实时 agent 事件；整书：持久化活动
   ↓ 展开
第三层 理由与依据（新 InkReasoning）          —— 审校 issue 三段式；工具回执摘要
```

默认只显示第一层；无轨迹数据时第二层入口不出现（不显示空壳）。

### 6.2 轨迹视图模型（两来源统一）

`InkTrace` 消费统一的 `TraceEntry`，由适配器把两种来源归一：

```ts
interface TraceEntry {
  key: string            // 幂等键
  at?: string            // 时间（持久化来源有；实时来源为本地到达时刻）
  kind: 'STEP' | 'TOOL' | 'DECISION' | 'SETTLEMENT' | 'CANON' | 'STAGE'
  status: 'running' | 'done' | 'failed' | 'info'
  nodeId?: string
  step?: number
  tool?: string
  detail?: string        // 回执摘要 / 决策原文 / 失败原因
  chapterOrdinal?: number
}
```

| 来源 | 适配 |
|---|---|
| 实时 `agent`（单章） | `STEP`→`status`（RUNNING=running；终态需后端补发，见 6.5-P2a）；`TOOL_CALL`+`TOOL_RESULT` 按 `callId` 配对；`FINISH_REPORT`→`done/failed` |
| 持久化活动（整书） | `STAGE/TOOL/DECISION/SETTLEMENT/CANON` 直接映射；`at` 用服务端时间 |

**权威性**：同一次运行只会有一种来源（单章同步流 vs 整书异步），不存在冲突合并。前端按「有实时事件用实时，否则拉活动 API」二选一，不双写。

### 6.3 组件设计

| 组件 | 职责 | 关键 props | 无障碍 |
|---|---|---|---|
| `InkTrace.vue` | 轨迹列表；折叠；按 kind 渲染 | `entries: TraceEntry[]`、`running`、`source: 'live' \| 'persisted'` | `role="list"`/`listitem`；展开按钮 `aria-expanded`；failed 项 `role="alert"` |
| `InkReasoning.vue` | 单条单章 `Issue` 三段式展开 | `issue: ChapterIssue`、`index` | `aria-expanded` + `aria-controls`；`evidence` 用引用块样式 |
| `PlanScroll.vue` | 卷/章计划 vs 进度 | `volumes`、`chapters`、`planRevision`、`planMatches` | 进度双通道（文本 + 条）；divergence 提示 `role="status"` |
| `CiteMark`（Tiptap mark） | 正文内联引用 | `pageId`、`label`、`state` | 渲染为可聚焦按钮，`aria-label="引用设定：{title}"` |

改造既有：`ReviewInk.vue` issues 区接 `InkReasoning`（保留 `data-review-ink`/`data-dimension`/`data-low` 钩子与默认折叠）；`PipelinePanel.vue` 卷轴下方加「查看步骤」入口。

### 6.4 前端状态流

1. `utils/sse.ts`：识别 `event: agent` → `{ type: 'agent', event }`；未知仍归 `raw`。
2. `sseReducer.ts`：`StreamRunState` 增 `trace: TraceEntry[]`；按 `kind` 归约（STEP 按 `(nodeId, step)` 幂等；TOOL_CALL/RESULT 按 `callId` 配对——需后端补 `callId`，见 6.5-P2b）。
3. 轮次切换不清空 trace（跨轮保留，按 `nodeId` 分组）。
4. 整书侧：新增 `useRunActivity`（复用 `WholeBookRunPanel` 现有轮询节奏），产出同构 `TraceEntry`。

### 6.5 后端增量（最小化，按依赖排序）

**P2a 补发 STEP 终态**（否则「失败可见」无数据源）
`AgentRuntime` 在 `recordStep(... "DONE"/"FAILED" ...)` 之后补 `emitStep(task, step, "DONE"|"FAILED")`；覆盖 `:284`、`:315`、`:322`、`:329` 四处。异常路径（模型调用抛错 `continue`）需补 `FAILED` 事件。
性质：可见性改动，不改控制流。

**P2b 扩 tool 载荷 + 加 callId**
`TOOL_CALL` 增 `callId`（`AssistantMessage.ToolCall.id()`）与 `reason`（若模型给出，没有则为空）；`TOOL_RESULT` 增 `error`（失败摘要）。不改工具执行语义。
若 `reason` 拿不到（Spring AI 的 `ToolCall` 无 reason 字段），则**放弃 reason**，只补 `callId` 与 `error`，并把 §6.5 的「思考由 reason 承载」改为「由 HYPOTHESIS 承载」（需同时接 HYPOTHESIS 发射，见 P2c）。

**P2c 接 HYPOTHESIS 发射**（可选）
Critic L2 已有假设队列逻辑，补 `emitAgent(AgentEvent.hypothesis(...))`。仅在 autonomy 开启时生效。

**P4 引文协议**
- `PromptTexts`/`WriterAgent`：引用正典设定时输出 `[wiki:{id}]`，只引用上下文出现的 id。
- 解析：正文保留标记，展示层转 `CiteMark`；导出前剥离（两处都要测）。
- 校验：生成后比对 id 是否存在、是否在上下文；结果经 `emitAgent(AgentEvent.citationCheck(...))` 下发，未通过标 `failed` 不静默删除。
- 存储：见 §10 决策 1。

**明确不做**：模型原始思维链（provider 不保证透出）。

### 6.6 分期（修正 v1：P2 不再是零后端）

| 期 | 内容 | 后端改动 | 可独立验收 |
|---|---|---|---|
| P0 | 正文最小格式（`textToTiptapDoc` 解析 + 行内解析复用 + Java 同规则实现） | 有（P0b：整书采纳路径对齐） | 是 |
| P1 | 审校理由展开（`InkReasoning` + `ReviewInk`） | 无 | 是 |
| P2 | 步骤轨迹（`sse.ts`/`sseReducer`/`InkTrace` + 持久化活动适配） | **有**（P2a/P2b 必需） | 是 |
| P3 | 计划-进度（`PlanScroll` + 按 planId 拉卷） | 无 | 是 |
| P4 | 引文协议（Writer 标记 + `CITATION_CHECK` + `CiteMark` Tiptap mark） | 有 | 是 |
| P5 | 默认配置产生单章轨迹（Writer/Planner 轻量步事件） | 有 | 是 |

P1、P3 零后端可先交付；P2 需小后端增量（P2a/P2b）；P4/P5 依赖 §10 决策。P0 排在 P4 之前，因为引用解析与格式解析共用同一个「文本 → 行内节点」解析器（见 6.7）。

### 6.7 正文最小格式（P0）

#### 范围：只做五类，不做完整 Markdown

| 源 | 目标节点 | 说明 |
|---|---|---|
| 行首 `## `（1–6 级） | `heading` level **2** | 与工具栏只提供 H2 一致（`DraftPaper.vue:367`）；更深层级压平为 H2，避免出现编辑器无法再创建的层级 |
| `**文本**` | `bold` mark | 未闭合保留字面 |
| `*文本*` | `italic` mark | 同上；与 `**` 同时出现时长标记优先 |
| 行首 `> ` | `blockquote` | 连续行合并为一个引文块 |
| 独立行 `---` | `horizontalRule` | 仅在整行只有 3+ 个 `-` 时生效 |

明确不做：列表、链接、表格、行内代码、脚注、图片。这些在模型输出里占比低，但会引出导出/阅读端一致性、XSS 面与工具栏补全，收益不抵成本。

#### 唯一解析入口：`parseInline`

新增纯函数 `parseInline(text): JSONContent[]`，把一段文本切成 `text` / `text+bold` / `text+italic` 节点序列。它被三处复用：

1. **块级**：`utils/tiptap.ts` 的 `textToTiptapDoc` 从「每行一个 paragraph」升级为先识别块级（heading / blockquote / hr / paragraph），再对每块内容跑 `parseInline`。一次替换覆盖三个调用点：流式竣工落稿（`useChapterGeneration.ts:71`）、朱批插入与替换（`DraftPaper.vue:194,200`）、非 JSON 兜底（`draftText.ts:15`）。
2. **载入归一**：`sanitizeTiptapContent` 的 `walkClean` 对已存在的 `text` 节点也跑 `parseInline`，把老草稿里的字面 `**` 就地转成 mark。该操作幂等（已是 mark 的节点不含标记），因此**不需要数据迁移脚本**。
3. **P4 引用**：`[wiki:id]` 的切分复用同一函数，只多加一条标记规则，不另写第二个解析器。

解析顺序**固定**，不可调换：

```
删跨 chunk 注释 → 章节标题丢行（沿用 draftText.ts:54 既有正则）
              → 块级识别（heading / blockquote / hr）
              → 行内解析（bold / italic）
```

章节标题丢行必须在前：否则 `## 第三章 …` 会先被解析成 heading，正文里就多出一个与 Outline 重复的标题。这是现有规则（`draftText.ts:54`、`DraftTextSanitizer.java:61-63`），本方案只要求保持顺序。

#### 语义边界：状态存原文，边界处清洗

**必须先纠正一处会导致功能失效的现状**：`sseReducer.ts:86` 把 `sanitizeDraftText` 的结果写回 `streamText`，而该字段同时是**竣工落稿的来源**（`useChapterGeneration.ts:71`）与**采纳插入的来源**（`useAiCreation.ts:185`）。若沿用「流式中剥除标记」的思路，格式会在落稿前就被永久剥掉，等于没做。

因此确立「状态存原文、边界处清洗」：

| 层 | 位置 | 行为 |
|---|---|---|
| 状态 | `sseReducer.ts:86` | 只追加原文，不再剥除（注释与 Markdown 标记都保留） |
| 渲染 | 流式预览（`ChapterCreateDialog.vue:235`）与朱批浮层 `note.text` | 渲染前跑 `sanitizeDraftText(text, 'streaming')`：删注释 + 剥标记，避免 `**` 与半截 `<!--plot:` 在预览里闪现 |
| 落稿 | `textToTiptapDoc`（四个调用点共用） | 先删完整/半截注释，再按下方固定顺序解析为结构 |

`sanitizeDraftText(text, mode = 'final')` 两种模式：

| 模式 | 行为 | 用途 |
|---|---|---|
| `final`（默认） | 删 HTML 注释（含半截），**保留** Markdown 标记 | 载入、阅读、交给解析器 |
| `streaming` | 删 HTML 注释（含半截），**剥除** Markdown 标记 | 仅渲染层预览 |

`streamText` 其余消费点按新语义复核：

- 字数统计（`ChapterCreateDialog.vue:227`、`useChapterGeneration.ts:72`）：`countWords` 只数汉字与字母数字串，`**` 不计数，原文与剥除结果同值，无需改。
- 简介提取（`useChapterGeneration.ts:107`）：需先跑 `streaming` 清洗，否则简介里会带 `## `。
- 乱码检测（`useChapterGeneration.ts:89`）：对原文执行，无影响。

流式期预览仍是干净文本，竣工时结构化稿一次性替换——只有**一次**格式出现，不在流式期逐字闪变。

#### 后端：`DraftTextSanitizer` 不动，`BookAdoptionService` 对齐

- **`DraftTextSanitizer.clean` 保持现状继续剥**。它服务的是**纯文本出口**（阅读端、字数、定稿事件、RAG chunk），不是编辑器。由此确立本次改造的核心不变式：

  > 格式只存在于 Tiptap 结构里；一切纯文本出口一律拍平，`**` 永不泄漏给读者。

  这条不变式也解释了为什么保存路径（`CreateBookServiceImpl.java:199-201`）无需改动：前端已把 `**` 变成 mark，文本节点里不再有标记，`clean()` 对标记无操作。
- **`BookAdoptionService.document()` 需按同一规则产出结构**（`bookcreation/BookAdoptionService.java:243-246`）。它现在只是按行拼 paragraph，整书采纳章会保留字面 `**`，与单章主动生成不一致。这是 P0 唯一的后端改动（P0b）。

#### 防分叉：共享测试样例

前端 `draftText.ts` 与后端 `DraftTextSanitizer` 已是一份规则两处实现（2.9），P0 会再加两处（TS 解析器 / Java 解析器）。缓解手段是**共享样例**：一份 `format-cases.json`（`input` → 期望 doc 结构 / 期望纯文本），Vitest 与 JUnit 各读同一份文件断言。规则改动必须同时改样例并让两侧都通过，否则门禁失败。

#### 已知退化（显式接受）

- **读者端看不到格式**：发布入库仍是拍平纯文本（`BookInfoServiceImpl.java:597`），作者加粗的句子读者看到的是普通文字，字数不变、内容不变。是否改变这一契约见 §10 决策 4。
- **层级压平**：`###` 与 `##` 都成 H2，因为编辑器不提供 H3。

## 7. 验收标准

1. 每条单章 issue 可展开看到 evidence / problem / suggestion；默认折叠仍只显示前 4 条。
2. 单章流有 agent 事件时可下钻看到步骤轨迹，**STEP 失败可见并播报**（依赖 P2a）；整书运行可从持久化活动看到 TOOL/DECISION/SETTLEMENT/CANON 轨迹。
3. 计划-进度对照标明所用计划版本；`planMatches=false` 时显式提示「本任务基于旧确认版」。
4. P4 后：正文引用可点开回指 wiki 页；校验未通过的引用有显式失败标记且不静默移除。
5. 无障碍：轨迹/理由键盘可操作，`aria-expanded` 正确；失败 `role="alert"`；reduced-motion 无动画。
6. 兼容：无 agent 事件时不出现空面板；`PipelineScroll` 既有 `data-seg-*` 与测试不变；老后端不报错。
7. P0：模型输出的 `## ` / `**` / `*` / `> ` / `---` 在稿纸中呈现为 heading-2 / bold / italic / blockquote / hr，正文不出现字面符号；老草稿载入时字面标记被转成 mark（幂等，二次载入不再变化）。
8. P0：纯文本出口（阅读端、字数统计、定稿事件、RAG chunk）不含 Markdown 标记；整书采纳章与单章主动生成的格式结果一致（共享样例双侧通过）。

## 8. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 整书主流程无 SSE 事件，若只做实时轨迹功能形同虚设 | 轨迹视图模型双来源（6.2），整书走持久化活动 API |
| STEP 无终态导致 RUNNING 点永久停留 | P2a 补发终态；补发前 UI 用「进行中」文案而非假装完成 |
| 轨迹信息量大变噪音 | 默认折叠 + 按阶段过滤 + 超 50 步折叠 |
| Tiptap mark 破坏正文往返/自动保存 | 先只读预览支持引用，编辑态延后；mark 的 parse/serialize 单独测试 |
| `[wiki:id]` 泄漏到导出/正文 | 展示层解析 + 导出剥离，两处测试 |
| `ReviewInk` 改造破坏既有测试 | 保留既有 data 钩子与默认折叠行为 |
| 事件乱序/重复（重连、回锋） | 幂等键 `(nodeId, step, kind, callId)`；不依赖到达顺序 |
| 两套 issue 模型混用 | P1 只做单章 `Issue`；整书 issue 适配放 P4 后单独排期 |
| 清洗/解析规则前后端各一份，易分叉 | 共享 `format-cases.json` 样例，Vitest 与 JUnit 同源断言；改规则必须同时过两侧 |
| 流式期半截 `**` 导致格式闪烁 | 状态存原文、渲染层用 `streaming` 模式剥除；落稿走 `textToTiptapDoc` 统一清洗 |
| 原文未剥除的标记从某条边界漏出（如直接渲染 `note.text`） | 文本→文档路径全部收敛到 `textToTiptapDoc`；渲染边界统一走 `sanitizeDraftText(..., 'streaming')`；测试覆盖四个调用点与朱批浮层 |
| 老草稿字面标记在载入后突变 | `walkClean` 对 text 节点跑同一 `parseInline`（幂等），不写迁移脚本；样例覆盖老草稿场景 |
| 格式解析「救活」重复章节标题行 | 解析顺序前置既有「剥 # 后命中标题正则则丢行」规则（`draftText.ts:54`） |
| 编辑器格式传不到读者端，作者误以为读者看得见 | 文档显式声明退化（6.7）；是否改契约见 §10 决策 4，不在 P0 内偷偷改 |

## 9. 留给实施者的裁量

- 轨迹视觉：建议沿用墨线节点，纵向「笔迹连线 + 步序号」，样张阶段定。
- 默认展开：全折叠，仅展开当前 RUNNING 阶段。
- 单章 issue 排序与默认展开：按 `HIGH → MEDIUM → LOW` 排序，`HIGH` 默认展开。
- `PlanScroll` 是否复用 `WholeBookRunPanel` 的进度映射：建议复用数据映射，视觉重做。
- 格式解析是「先块级再行内」还是走成熟 Markdown 库（如 `marked`）：建议手写约 80 行的窄解析器。理由：只支持五类语法、要保留章节标题丢行这条业务规则、要能幂等作用于既有 text 节点——引库后仍要写一层适配，净收益为负。

## 10. 需要你决策的四点

1. **正文是否保留 `[wiki:id]` 标记**：保留并由展示层解析（导出时剥离），还是落库前剥离、另存引用索引？
2. **默认配置下是否发轻量步事件**（P5）：保持现状（仅开自主性才见单章轨迹），还是为 Writer/Planner 增加只读观测事件？
3. **是否接受 P2 的小后端增量**（P2a 补发 STEP 终态 + P2b 扩 tool 载荷）：这是 v1「P1–P3 零后端」被推翻后的新增范围，需要你确认是否纳入本轮。
4. **读者端是否显示格式**：保持纯文本（发布侧 `book_content` 仍是拍平文本，格式只有作者可见），还是让发布携带结构（改 `book_content` 契约 + 阅读端渲染 + 导出/搜索/RAG 三处口径）？P0 默认按前者交付。

## 11. 不在本轮做的事

- Checkpoint 回滚、工具调试台、Terminal / Stack Trace / Test Results。
- 模型原始思维链 token 透出。
- 整书卷审 issue 的三段式展示（无 suggestion 字段，需另设计）。
- 完整 Markdown（列表 / 链接 / 表格 / 行内代码 / 脚注 / 图片）与富文本协同。
- 跨书/跨版本过程对比。
- 把过程可视化塞进现有 UI 优化 13 任务计划（两套独立验收）。
- 替换编辑器架构（Tiptap → markdown-it / CodeMirror 源码编辑）。评估结论见 §12，已否决。

## 12. 决策记录：编辑器保持 Tiptap（2026-12-16）

**结论：不替换 Tiptap，编辑功能保留。** markdown-it 不作为编辑器方案引入。

评估依据（若日后有人再提，先看这段）：

1. **不同层**：markdown-it 是「字符串 → HTML/token」解析器，没有文档模型、选区、撤销栈、光标坐标。换它等于把 WYSIWYG 换成「Markdown 源码 + 预览」，不是换库。
2. **硬障碍**：朱批边际批注依赖 ProseMirror 的 `coordsAtPos`（`DraftPaper.vue:294`）与 `Decoration`（`DraftPaper.vue:58`），锚点是文档位置（`CreatorView.vue:584,589`）。`<textarea>` 没有坐标 API，要自建 mirror-div 测量层——等于重写 view 层；不做则朱批退回侧栏列表，丢失产品特性。
3. **存储与后端**：`create_book.content` 是 JSONB（`CreateBook.java:59-60`），后端 **10 处** `ChapterText.plainText` 依赖节点结构（字数、RAG 结算、续写上文、卷审、发布）。改存 Markdown 需改这 10 处、处理列表/链接等 `DraftTextSanitizer` 不认识的语法、并做存量 JSON→Markdown 迁移；且 `create_book` 是基础表，DDL 不在仓库 `sql/` 里，改列类型不可复现。
4. **收益只有体积**：`CreatorView` chunk 447 KB 中 Tiptap/ProseMirror 占大头，换掉可省约 300 KB；代价是丢掉稿纸感与边际朱批。体积问题用路由级懒加载解决更划算。

**保留的后续可能**：若日后确认「读者端要看到格式」，走窄版本——编辑仍用 Tiptap，**发布时**把 Tiptap JSON 转 Markdown 落 `book_content`，阅读端用 `markdown-it({ html: false, breaks: true })` 渲染（`html: false` 因为全站当前零 `v-html`，不能开 HTML 注入面；`breaks: true` 因为存量正文是单换行纯文本）。该路线不改编辑器，但需与 P0 共用 `format-cases.json` 保证两侧格式一致。是否做仍取决于 §10 决策 4。

顺带记录：`@tiptap/extension-character-count` 已安装但未使用（字数走自写 `countWords`，`CreatorView.vue:231` 注释说明是刻意不用），可择机从依赖移除。
