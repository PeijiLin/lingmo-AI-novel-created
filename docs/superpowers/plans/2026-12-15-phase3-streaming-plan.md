# 第三期：SSE 合并、心跳与流式可见性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 后端 content 事件合并（50ms/64字）+ 静默心跳 + 前端合批呈现/增量清洗 + resume 可见标记与分片自适应，五步分阶段落地，协议向后兼容。

**Architecture:** 合并收口在 `ProgressEmitter` 内部（所有 transform 调用方透明）；心跳为 SSE 注释行（前端 parser 已锁定忽略语义）；前端合批在 composable 回调层、清洗在 reducer 层；可见性经 `StageEvent.resume` 可选字段加法扩展。

**Tech Stack:** Java 17 / Spring Boot 3 / Reactor Sinks / Vue 3 + TS / Vitest（jsdom）/ JUnit 5 + Mockito。
**Spec:** `docs/superpowers/specs/2026-12-15-phase3-streaming-design.md`

## Global Constraints

- 协议零变更：event 名与 data 形状不变；新增的只有 `: heartbeat` 注释帧与 `StageEvent.resume` 可选字段（老客户端自动忽略，已有测试锁定）。
- DISCARDING emitter 行为不变（仅早退省序列化）；StreamGuard/DraftStreamSanitizer 语义与触发点不变（拦截仍在合并之前）。
- 合并配置 `novel.pipeline.sse-merge-ms=50`、`novel.pipeline.sse-merge-chars=64`（≤0 = 关闭合并）；心跳配置 `novel.pipeline.sse-heartbeat-seconds=20`（≤0 = 关闭）。
- 前端既有锁定契约不得破：REVISION 整稿替换、连续 REVISION 只留最后版本、POLISHING 草稿生命周期、乱码终检、StreamingInkText 自定义 minChunkChars 用例。
- 代码类与方法加必要简单注释；不自动 commit（每步结束汇报，等用户确认）；每步全量回归（后端基线 1533、前端基线 582）+ 关键步浏览器冒烟。

## Review Focus

1. **合并吞序**：content 缓冲在 REVISION/COMPLETED 之后到达 → Task 1 保序测试（emitStage 前 flush）。
2. **过滤器尾巴丢失**：DraftStreamSanitizer 扣住的半截标记在合并 flush 时序中被吞 → Task 1 组合用例（过滤器 + 合并同开，终文与逐 chunk 基线全等）。
3. **心跳线程泄漏/双发**：异常路径未停、心跳与真实事件交错乱序 → Task 2 测试（complete/error 后无心跳帧；计数 ≥1）。
4. **前端合批串稿**：旧批 content 跨 REVISION 到达新稿 → Task 3 用例（content 攒批中插 REVISION，断言先 flush 旧批再清缓冲）。
5. **增量清洗误伤**：跨批半截 `<!--`/半行强调被误清洗或残留 → Task 3 终态全量兜底 + 乱码终检用例保持绿；实现风险高则降级合批后全量清洗并记 Ruling。
6. **resume 标记误置**：普通重写回锋误标续写 → 只在断点续写分支与恢复稿置位（Task 4 后端断言两置位点、前端徽标仅 resume 时亮）。

---

### Task 1（S1）: ProgressEmitter 内部 content 合并 + discarding 早退

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/ProgressEmitter.java`（攒批缓冲 + flush 点 + discarding 早退 + 合并参数构造）
- Modify（装配）：`lingmo-server/src/main/java/com/linpj/novel/create/pipeline/PipelineEntry.java`（`create()` 处传配置参数；配置类见接口）
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/config/SseStreamingProperties.java`（`novel.pipeline.sse-merge-ms/chars`、`sse-heartbeat-seconds`）
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/pipeline/ProgressEmitterTest.java`（追加）

**Interfaces:**
- Produces: `ProgressEmitter.create(Duration mergeWindow, int mergeChars)` 兼容构造（供 PipelineEntry 注入配置）；无参 `create()` 委托（50ms/64）。`emitContent` 在 discarding（sink==null）时直接 return；攒批规则：缓冲文本达 mergeChars 或距首个缓冲 chunk ≥ mergeWindow（下一次 emitContent 时判定 flush）时发出合并事件；`emitStage/emitAgent/flushContent/complete/error` 前先 flush 缓冲。合并关闭（mergeWindow≤0 或 mergeChars≤0）时逐 chunk 直发（旧行为）。

- [ ] **Step 1: 写失败测试**——快速连发 100 个 2 字 chunk：订阅收集 content 事件，断言合并后事件数 ≤ 原数/5 且拼接文本与原序全等；emitStage 前 flush 保序（content→stage(REVISION)→content 序列不乱）；discarding 时 JsonUtil 不被调用不可测则以「无事件且不抛错」替代断言并注明；mergeWindow=0 时逐 chunk 直发（事件数=100）；过滤器跨 chunk 扣字与合并组合的终文不变。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**（同步攒批：`StringBuilder` 缓冲 + `System.nanoTime` 窗口判定；注意 `flushContent()` 既有语义——过滤器尾巴先于合并缓冲发出）。
- [ ] **Step 4: 跑测试确认通过**（含既有 ProgressEmitterTest 全量：过滤器跨 chunk、discarding 全吞、断连不阻塞、单例并发）。
- [ ] **Step 5: 汇报**（本步结束浏览器冒烟：真实生成一章目检流式恢复正常 + DevTools 查事件频次下降）。

### Task 2（S2）: 静默心跳（SSE 注释行）

**Files:**
- Modify: `ProgressEmitter.java`（`startHeartbeat()`/`stopHeartbeat()`；`complete()`/`error()` 自动停；心跳间隔构造参数或 setter）
- Modify: `PipelineEntry.java`（run 路径启动心跳）
- Test: `ProgressEmitterTest`（追加）

**Interfaces:**
- Produces: `void startHeartbeat()` 幂等（已启动不重复建调度器）；心跳帧 = `ServerSentEvent` comment 行（Spring 序列化为 `: heartbeat`），经 `tryEmitNext` 发出、失败忽略；`stopHeartbeat()` 停调度并释放线程（daemon 单线程，懒创建于首次 start，与 sink 同生命周期）。

- [ ] **Step 1: 写失败测试**——启动心跳后订阅计数：短间隔（构造注入小间隔供测试）内收到 ≥2 帧注释事件且无 content/stage 事件混入；complete() 后再等一周期无新帧；重复 start 不翻倍发帧。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**（调度器懒建；discarding emitter 的 startHeartbeat 为 no-op）。
- [ ] **Step 4: 跑测试确认通过**；前端回归 `sse.spec.ts` 注释行用例保持绿（零改动验证）。

### Task 3（S3）: 前端合批呈现 + idle 统一 + 增量清洗

**Files:**
- Modify: `lingmo-web/src/composables/useAiCreation.ts`（content 合批 80ms/256字、非 content 穿透、idle 300_000 保持）
- Modify: `lingmo-web/src/composables/useChapterGeneration.ts`（同款合批 + 补传 `idleTimeoutMs: 300_000`）
- Modify: `lingmo-web/src/composables/sseReducer.ts`（增量清洗或降级合批后全量清洗，二选一在本任务内决断并记 Ruling）
- Test: `useAiCreation.spec.ts`、`useChapterGeneration.spec.ts`（追加合批时序/idle 用例）；必要时 `sseReducer` 新增 spec

**Interfaces:**
- Consumes: Task 1 的合并事件流（前端合批与之叠加，总延迟上限 ~130ms）。
- Produces: 两个 composable 的事件回调先经合批器（`createContentBatcher` 内部小工具或内联实现）再 `reduceSseEvent`；`flush()` 在 run 结束/abort 时必调（防尾巴丢失）；合批窗口常量集中一处（两 composable 共用同一工具函数，避免两份拷贝）。

- [ ] **Step 1: 写失败测试**——假时钟下连发 content：80ms 内只触发一次 patch（断言 streamText 中间态不变、窗口后一次到位）；REVISION 插入时先 flush 旧批再清缓冲（最终文本只含新稿）；流结束 flush 尾巴不丢（COMPLETED 后文本含全部 chunk）；useChapterGeneration idle 参数断言（streamSse 收到 300_000）。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**（含清洗口径决断记录）。
- [ ] **Step 4: 跑测试确认通过**（前端全量 582+ 绿）+ 浏览器冒烟（预览生成链路：事件频次与贴底流畅度、静默期不误杀）。

### Task 4（S4）: resume 可见标记 + 阶段等待时长

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pojo/pipeline/StageEvent.java`（加 `resume` 可选字段 + `revision(code, round, resume)` 重载）
- Modify: `WriterRetryExecutor.java`（续写分支 REVISION 置 resume=true）、`WriterCriticLoop.java`（恢复稿 REVISION 置 resume=true）
- Modify: `lingmo-web/src/api/types.ts`（`StreamStage.resume?`）、`lingmo-web/src/composables/sseReducer.ts`（`resumePartial` 状态）、`lingmo-web/src/components/base/PipelinePanel.vue`（「断点续写中」徽标 + 当前阶段等待时长）
- Test: 后端 `PipelineProtocolTest`（resume 字段往返）、`WriterRetryExecutorTest`（续写事件 resume 断言）；前端 `useAiCreation.spec.ts`（resume 状态位）、组件测试（如既有 PipelinePanel spec 同目录追加）

**Interfaces:**
- Consumes: Task 1–3 的事件流。
- Produces: `StageEvent.isResume()/setResume(Boolean)`（Lombok 风格与既有字段一致）；续写两处 REVISION 调用点传 true；前端 `state.resumePartial` 仅由 resume=true 的 REVISION 置位、COMPLETED/FAILED 清除；等待时长自上次 STARTED/任意事件时刻本地计算。

- [ ] **Step 1: 写失败测试**（后端两条 + 前端状态一条）。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**。
- [ ] **Step 4: 跑测试确认通过**（前后端相关套件）。

### Task 5（S5）: StreamingInkText 分片自适应

**Files:**
- Modify: `lingmo-web/src/components/base/StreamingInkText.vue`（有效 minChunkChars 按文本规模放大）
- Test: `StreamingInkText.spec.ts`（追加长文本合批下限用例；既有自定义阈值用例保持绿）

**Interfaces:**
- Produces: 内部有效下限 = `text.length > 1500 ? Math.max(minChunkChars, 32) : minChunkChars`（props 默认不变）；降级 plain 阈值（3000）不变。

- [ ] **Step 1: 写失败测试**——2000 字文本以 8 字增量喂入（自定义 minChunkChars=8）：断言生成的 span 数显著小于逐 8 字（按 32 字下限），且拼接文本全等。
- [ ] **Step 2: 跑测试确认失败**。
- [ ] **Step 3: 实现**。
- [ ] **Step 4: 跑测试确认通过** + 浏览器冒烟收口（真实生成目检动画与贴底）+ 全量回归汇报。

---

## Self-Review 记录

- Spec 覆盖：§4.1→Task 1；§4.2→Task 2；§4.3→Task 3；§4.4→Task 4；§4.5→Task 5；§6 验收逐条对应各任务测试。
- 类型一致性：`StageEvent.resume` 定义于 Task 4、仅在该任务内产生与消费；合批工具 Task 3 内定义供两 composable 共用，不跨任务引用未定义符号。
- 已知留白（实施时决断）：增量清洗 vs 合批全量清洗（Task 3 Step 3 记录）；心跳间隔走构造参数或 setter（优先构造）；等待时长 tick 位置（Task 4）。
- 与一/二期衔接：一期 resume 标记落点即 §4.4 两处；二期 manifest 的 CONTEXT stage（StageCode.CONTEXT）不受影响（心跳不走 stage 通道）。
