# 章节生成效率 / 流式演示 基线证据（2026-12-14）

任务：整篇（整书/单章）生成慢、卡住只能重写、token 消耗大、流式演示卡顿无动态。
本文件只记录**静态代码证据**与**一处前端微基准**；未调用真实模型，未改业务代码。

## 1. 每次调用的输出量（token 主成本项）

| 位置 | 事实 | 证据 |
|---|---|---|
| 定向重写仍全量输出 | 重写 prompt 要求「直接输出修订后的完整正文」 | `agent/WriterAgent.java:247` |
| 润色全量重写 | Polisher 输入全章、输出全章 | `agent/PolisherAgent.java:106-108` |
| 润色复核双全文输入 | verifyPolish 原稿+润色稿全文进 prompt | `agent/CriticAgent.java:190-233` |
| 重写回路默认无收敛预算 | `convergenceGuard` 默认 false → 无 best-of、无 40% 修订预算 | `config/PipelineFeatures.java:41`；`pipeline/WriterCriticLoop.java:157,187` |

推论（未实测，按 2500 字/章、20-40 tok/s 估算）：REFINED 一章 = 写作 1 + 评审 1 + 润色 1 (+复核 1)，
命中 HIGH 再 +1 写 +1 评；输出 token 主要由"整章重写/整章润色"贡献，是耗时主因。

## 2. 目标字数没有进入写作 prompt

- `WriterContext` 无 targetWordCount 字段：`pojo/pipeline/WriterContext.java`（全字段核对）。
- `targetWordCount` 只在规则校验与整书指令串里出现：`pipeline/RuleCheckStage.java:87`、`bookcreation/BookCreationSnapshot.java:73-74`。
- 结果：单章工作台路径 Writer 不知道自己该写多长，可能超写（多花 token/时间），再被 `WordCountRule` 记 LOW 偏离。

## 3. 「卡住 → 只能重写」的三条真实路径

1. **单次写作 180s 硬超时，超时即整章重试**
   `WriterAgent.java:51,173`（`blockLast(WRITE_TIMEOUT)`）+ `pipeline/WriterRetryExecutor.java:104-113`：
   已流出的正文丢弃，`attempt++` 后从零 `write` 再来一次 → 双倍时间与 token。
2. **候选（整书）链路把超时判成不可重试**
   `blockLast(Duration)` 抛 `IllegalStateException`，`bookcreation/BookModelFailure.classify` 无匹配 → `Kind.RESPONSE`（retryable=false）
   （`BookModelFailure.java:83-100`）→ 整章直接失败。
3. **流式安全拦截也走整章重生成**
   `WriterRetryExecutor.java:80-103`：命中后以 partial 为原稿做"修复式重写"，仍输出全章。

## 4. 流式演示：事件粒度过细 + 前端全量处理

- 后端每个模型 chunk 一次 SSE：`WriterAgent.doWrite` onChunk → `ProgressEmitter.emitContent` →
  `JsonUtil.toJson(Map.of("text", safe))` 每 chunk 一次序列化（`pipeline/ProgressEmitter.java:56-65`）。
  2500 字章节按 2 字/chunk ≈ 1200+ 事件。
- 前端每个 content 事件都对**全量累计正文**跑 4 个正则 + split/join：
  `composables/sseReducer.ts:76-79` → `utils/draftText.ts:sanitizeDraftText`（O(n²)）。
- 前端每 chunk 触发贴底滚动（读 scrollHeight 强制布局）：`components/base/VermilionNote.vue:96-107`。
- 流式文本按 chunk 生成独立 span（80 字以上才合批，>3000 字降级）：
  `components/base/StreamingInkText.vue:18,25,84`。
- 微基准（本机 Node 22，复刻 sanitizeDraftText，1500 事件/3000 字）：总 13.1ms、0.0088ms/事件
  → **纯清洗不是主因**；卡顿更可能来自逐事件 DOM 更新 + 贴底重排 + 长列表 span。
  脚本：`.temp/bench-sanitize.js`，输出见下。

## 5. 没有"动态"的两段静默期

- PLANNING / CRITIC / POLISH_VERIFY 都是非流式 `spec.call()`，期间只有一次 `STAGE STARTED`，无字节、无心跳。
  证据：`agent/CriticAgent.java:156-157`、`pipeline/PolishStage.java`（verify 走 CriticAgent.verifyPolish）；
  前端仅在 90s→5min 空闲熔断上兜底（`composables/useAiCreation.ts:21`）。
- 异步通道完全不发正文，只每 3s 轮询阶段名：`useAiCreation.ts:207-246`。

## 6. 整书链路的额外重复烧钱点（审计已列，本次复核确认）

- 租约续约拿全局准入锁、心跳池 2 线程、15s 一次：`bookcreation/BookLeaseHeartbeat.java:36-46`、
  `bookcreation/BookChapterExecutionService.java:112-119`。DB 抖动 → 租约过期 → 章节被另一实例重算。
- PRECISE 双评审串行：`pipeline/ModeOrchestrator.java:280-299`（A、B 两稿评审可并行）。

## 7. 微基准原始输出

```json
{"chapterChars":3000,"eventsPerChapter":1500,"sanitizeTotalMs":13.1471,"perEventMs":0.008764733333333333,"sanity":true}
{"chapterChars":3000,"eventsPerChapter":750,"sanitizeTotalMs":6.6175,"perEventMs":0.008823333333333332,"sanity":true}
```

## 待确认（无实测）

- 真实模型的 tok/s、首 token 时延、DeepSeek 前缀缓存命中率——需一次带计量的真跑采样。
- 用户所说「整篇」是整书任务链还是工作台单章预览——影响优先级（整书还叠加租约/队列成本）。
- 卡顿的具体主观位置（朱批卡正文 / 流水线卷轴 / 稿纸）——需一次录屏或 DevTools 长任务采样。
