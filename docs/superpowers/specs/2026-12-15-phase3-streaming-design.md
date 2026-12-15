# 第三期：SSE 合并、静默心跳与流式可见性设计

日期：2026-12-15 · 状态：待批准 · 上位：一期设计非目标三期项（SSE 事件合并、前端增量渲染、静默阶段心跳）+ 断点续写可见性
基线盘点：2026-12-15 子代理盘点结论（后端 emitter/前端 reducer/渲染三链路，见 §2）

## 1. 意图与为什么

一期、二期解决「卡住不重来」与「token 浪费在上下文上」；三期解决基线证据第 3 症结：生成过程看不到动态、界面卡顿。盘点确认三条真实路径：

1. **事件粒度过细**：后端每个模型 chunk（1~3 字）发一个 SSE content 事件，一章 800~2500 个事件，每个事件前端做全量文本清洗（O(N²)）、全量响应式替换、贴底布局读写；典型单章渲染出 300~600 个动画 span。
2. **静默期无信号**：PLANING/CRITIC 等非流式调用期间只有一发 STARTED，前端文案与写作期无区别，用户无法区分「审校中」与「卡死」；唯一防线是前端 90s/5min 空闲熔断（且预览链路漏传 300s 覆盖，仍走 90s）。
3. **续写不可见**：断点续写在协议上是普通 REVISION，前端一律画成「回锋」，用户不知道发生了断点续写。

## 2. 目标 / 非目标

**目标**
- 后端 content 事件合并（时间或字符阈值先到先发），协议零变更，老前端与 mock 测试零感知；discarding 模式早退省序列化空转。
- 静默阶段有周期心跳（SSE 注释行），前端零改动即不再误判卡死；阶段区显示当前阶段名与已等待时长。
- 前端每事件成本从「全量清洗+布局」降为「增量/批量呈现」；idle 超时口径统一（修预览链路漏传）。
- 续写可见：StageEvent 加可选 `resume` 标记，前端显示「断点续写中」；适用于同代续写与检查点恢复稿两条路径。
- DOM 分片随文本规模自适应（长文放大合批下限），动画 span 数随章长亚线性。

**非目标**
- 不改 SSE 协议结构（event 名/data 形状不变；仅新增注释心跳与可选字段，老客户端自动忽略）。
- 不改生成拓扑、回压语义（合并只攒批已产生的 chunk，不改变模型调用与安全门顺序；StreamGuard 仍在合并之前拦截）。
- 不做虚拟滚动/分段懒加载正文（阅读器域，另行规划）；不改整书轮询通道数据结构（仅可加展示字段）。
- 不动一期的续写触发逻辑与二期的装配开关。

## 3. 方案比较

| 方案 | 做法 | 取舍 |
|---|---|---|
| **A（选定）分阶段五步** | S1 后端合并 → S2 心跳 → S3 前端合批呈现+idle 统一 → S4 resume 标记+阶段等待显示 → S5 分片自适应。每步独立门禁 | 每步可单独回退；S1 后事件量已降一个量级，S3 解决慢流场景布局频次 |
| B 只做后端（合并+心跳） | 不动前端；靠后端合并把事件压到 ~40-80/章 | 改动最小、零前端风险；慢流（<64字/50ms 窗口的长生成）仍有数百事件触发布局读写，静默等待显示缺失 |
| C 只做前端合批 | 后端不动，前端批处理呈现并增量清洗 | 网络/SSE 事件数不变（弱网下仍多），后端序列化浪费保留；且老客户端无收益 |

选 A：S1+S2 是协议兼容的后端单点改造（本仓已有 StreamGuard「扣留+flush」先例同形态），S3/S4/S5 为前端内部优化，均不破既有契约测试。

## 4. 设计（锁定决策）

### 4.1 S1 后端合并（ProgressEmitter 内部）

- `emitContent` 内部攒批缓冲：合并窗口 = **50ms 或 64 字符**先到先发（以合并后文本长度计）；`emitStage/complete/error/flushContent` 前强制 flush 保序（阶段事件不被内容吞没、终态不丢尾）。
- DISCARDING 模式 `emitContent` 入口早退（省 Map+Gson），行为不变。
- 合并点在 StreamGuard/DraftStreamSanitizer 之后（emitter 是最后出口），「先拦截后合并」不变；`DraftStreamSanitizer.flushContent` 的收尾顺序：emitter 的 flushContent 先放行过滤器尾巴再发合并缓冲（实现时以 ProgressEmitterTest 既有用例锁定）。
- 配置：`novel.pipeline.sse-merge-ms`（默认 50）、`novel.pipeline.sse-merge-chars`（默认 64）经构造注入；0/负值视为关闭合并（逐 chunk 直发，测试与逃生开关）。
- 同步攒批（调用线程内累积 + 时间窗口用单调时钟判定，不新建线程）；时间触发依赖下一次 chunk 到达时检查——流速慢时尾巴可能迟到下一次 chunk，但 flush 点（阶段切换/终态）保证不丢。跨 chunk 的时间窗口无需后台线程。

### 4.2 S2 静默心跳（SSE 注释行）

- 同步链路运行期间每 `novel.pipeline.sse-heartbeat-seconds`（默认 20s）发一条 SSE 注释（`: heartbeat`），前端 parser 已有测试锁定忽略且重置字节级 idle 计时。
- `ProgressEmitter` 持单线程调度器（守护线程），`startHeartbeat()` 由 PipelineEntry.run 启动、`complete()/error()` 自动停止（收口点唯一）；discarding emitter 不启动。
- 不新增 stage 事件、不改协议；StageEvent 不加 HEARTBEAT 状态（避免污染 stages 列表与定位逻辑）。

### 4.3 S3 前端合批呈现 + idle 统一

- `useAiCreation`/`useChapterGeneration` 的 SSE 回调层加 content 合批：content 事件先攒 80ms 窗口（或攒满 256 字提前发），到期一次性 `reduceSseEvent` + patch；REVIEW/REVISION/COMPLETED/FAILED 立即穿透（先 flush 待发 content 再处理，保证保序与 REVISION 清缓冲语义）。
- `useChapterGeneration` 补传 `idleTimeoutMs=300_000` 与主链路对齐（心跳落地后两链路同为 5min 兜底）。
- 全量 `sanitizeDraftText` 改增量口径：合批后每批只对「新增 delta + 上批扣住尾行」清洗，REVISION/COMPLETED 时全量兜底一次。实现约束：既有锁定测试（REVISION 整稿替换、草稿生命周期、乱码终检）必须全绿；若增量实现风险高，降级为「合批后全量清洗」（事件数已降一个量级，成本可接受）并记录 Ruling。
- `ChapterCreateDialog` 的字数统计随合批自然降频，不单独改。

### 4.4 S4 可见性（resume 标记 + 等待时长）

- `StageEvent` 加可选字段 `resume`（Boolean，null=未标记）；工厂 `revision(code, round, resume)` 重载。置位点：`WriterRetryExecutor` 断点续写分支、检查点恢复稿（`WriterCriticLoop` resumedDraft 的 REVISION）。
- 前端：`StreamStage` 类型透传 `resume`；`sseReducer` 保存 `resumePartial`（REVISION 且 resume=true 时置位，COMPLETED/FAILED 清除）；`PipelinePanel` 在运行中显示「断点续写中」徽标。定位逻辑（pipelineScroll）不变：resume 的 REVISION 仍按回锋定位。
- 等待时长：`PipelinePanel` 用本地时钟（1s tick，仅 running 时）显示「当前阶段名 · 已等待 Ns」（自上次 STARTED 或最近事件时刻起算）；字段零协议成本，老行为仅文案增强。

### 4.5 S5 分片自适应

- `StreamingInkText` 有效合批下限随文本规模放大：文本 ≤1500 字用既有 minChunkChars（默认 8），>1500 字放大到 32 字，>3000 字本来已走 plain 降级。实现为内部计算属性，不改 prop 默认值契约；既有 spec（自定义 minChunkChars=2 的用例）保持通过。

## 5. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 合并缓冲吞掉阶段事件顺序（content 晚于 REVISION 到达） | emitStage 前强制 flush；S1 测试锁「content→REVISION→content」顺序 |
| DraftStreamSanitizer 尾巴在 flushContent 时序错位 | 以 ProgressEmitterTest 既有过滤器跨 chunk 用例为锁，新增合并+过滤组合用例 |
| 心跳线程泄漏（异常路径未停） | complete/error 必停 + 调度器 daemon + emitter 生命周期与任务绑定；启动失败只 WARN |
| 前端合批把 REVISION 前的旧 content 与新稿混批 | 非 content 事件穿透 flush；既有用例（连续 REVISION 只留最后版本）为锁 |
| 增量清洗跨界标记误伤（半截 `<!--`、半行强调） | 先合批后逐批清洗、终态全量兜底；风险高时降级全量清洗（§4.3 已预留） |
| StageEvent 加字段破老测试 | 可选字段 null 默认，Gson 逐字断言只加新字段用例 |

## 6. 验收

- 每步：相关单测 RED→GREEN + 全量回归（后端 1533 / 前端 582 基线）绿；S1/S3/S5 节点浏览器冒烟（真实生成时事件频次与渲染流畅度目检 + 截图）。
- S1 量化：以 ProgressEmitter 单测计数 —— 同一 chunk 序列合并后事件数 ≤ 原 1/5；flush 保序。
- S2 量化：静默期（>20s 无状态事件）前端 idle 计时被心跳重置（单测以假时钟/集成计数验证心跳帧数）。
- S3 量化：合批后 sanitize 调用次数与贴底布局读写次数随事件数下降 ≥5 倍（单测计数回调次数）。
- S4：续写路径事件带 resume=true（后端单测）；面板徽标出现（组件测试或浏览器目检）。

## 7. 留给实施者的决定

- 合并缓冲用调用线程时间窗判定（本设计倾向）vs 后台定时 flush（需新线程生命周期，倾向不用）。
- 前端合批窗口 80ms 与后端 50ms 的叠加是否冲突（总延迟上限 ~130ms，流式体感无碍；以此为据）。
- 等待时长 tick 的实现位置（PipelinePanel 内部 state vs composable）。
