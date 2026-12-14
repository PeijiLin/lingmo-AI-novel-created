# 章节断点续写与故障路径修复 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 整书章节写作超时/中断后从断点续写（同代内一次 + 跨代第 1 轮），不再整章重烧；超时按可重试 TIMEOUT 分类；修复租约续约抢准入锁；全部续写行为挂默认关闭的 `partial-resume` 开关。

**Architecture:** 不新增跨层异常传递——半截稿由 `WriteCapture` 持有器在 `WriterAgent.doWrite` 流内就地抓取；`WriterRetryExecutor` 捕获失败后先用裁剪前缀续写一次（候选链路先落 `WRITING:93` 断点并经 `journal.model` 计费），跨代恢复只做第 1 轮。`blockLast` 超时单独抛 `WriterTimeoutException`（cause=TimeoutException），由既有 `BookModelFailure.classify` 归为可重试 TIMEOUT，此修复不受开关控制。

**Tech Stack:** Java 17 / Spring Boot 3 / Spring AI（ChatClient/ChatModel）/ JUnit 5 + Mockito / Maven。本机 PATH 无 `mvn`，用 `~/.m2/wrapper` 的 Maven 3.9.16（见仓库实测记录）。

**Spec:** `docs/superpowers/specs/2026-12-14-book-chapter-partial-resume-design.md`（执行者须先读 spec；本计划只锁接口与测试）

## Global Constraints

- 开关 `novel.pipeline.features.partial-resume` 默认 `false`；关闭 = 不进任何续写分支（Spec §2、§5.6）。
- 超时识别（Spec §5.1）**不受开关控制**；非超时异常原样透传（现状行为不变）。
- 不改数据库表结构；断点复用 `creation_stage_artifact` + `novel_node_checkpoint`，round=93（`PARTIAL_DRAFT_ROUND`），tokens 记 0。
- `MIN_PARTIAL_CHARS = 200`：同代续写与跨代恢复都用这个阈值。
- 候选链路的续写调用必须经 `journal.model(node + ":CONT", ...)` 包裹（漏包即漏计量，Spec §5.3-4）。
- PRECISE 双稿首轮（`writeVariant` 直调）不覆盖，保持现状（Spec §2 非目标）。
- 跨代恢复只做第 1 轮；round>1 只做同代内续写（Spec §5.4，明示取舍）。
- 续写前缀统一用 `trimToSentence` 裁剪后的版本：模型输入、最终稿、下发三者一致（Spec §5.2）。
- 候选链路读开关用**部署值**（`PipelineFeatures.isPartialResume()`），不读请求级覆盖；主链路读合并后的请求级值（Spec §5.6）。
- 回归基线：`cd lingmo-server && mvn test` 全绿（当前 1453 tests / 3 skipped）。
- 每个 Task 结束 commit；**不推送**——推送由用户确认后单独执行（仓库 AGENTS.md 约定）。

## Review Focus

1. **非超时失败被误判成 TIMEOUT** → 触发错误的 defer 分类。测试：Task 1（`isBlockTimeout` 负例：`RuntimeException("conn refused")` 原样透传）+ Task 6（plain `IllegalStateException` 仍归 `RESPONSE`）。
2. **候选链路续写漏计费**（continueDraft 在 `journal.model` 外裸调）。测试：Task 4 断言 `journal.model("WRITING:1:<hash>:CONT", ...)` 被调用。
3. **短断点（<200 字）被跨代续上**，或落了一个永远对不上指纹的死检查点。测试：Task 3（短 partial 走整章重试）+ Task 4（`recoverPartialWriting` 长度/指纹校验拒绝短断点）。
4. **开关关闭时行为漂移**（多出 REVISION 事件或 continueDraft 调用）。测试：Task 3（`ResumeOptions(false,null)` → write 恰好 2 次、continueDraft 0 次、无额外 REVISION）。
5. **落盘失败掩盖原始异常**（journal.write 抛错把中断异常吞了）。测试：Task 4（journal.write 抛 RuntimeException → 续写照常执行并成功）。
6. **续写途中流式安全命中走了续写**。测试：Task 3（continueDraft 场景下 mock 命中 `StreamSensitiveHitException` 主链路行为断言仍在——若实施中发现该场景不可达，记录原因并跳过该断言）。

---

### Task 1: 超时识别 + WriteCapture（WriterAgent 基础）

**Files:**
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/WriterTimeoutException.java`
- Create: `lingmo-server/src/main/java/com/linpj/novel/create/agent/WriteCapture.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/agent/WriterAgent.java`
- Test: Create `lingmo-server/src/test/java/com/linpj/novel/create/agent/WriterAgentResumeTest.java`

**Interfaces:**
- Produces: `public final class WriterTimeoutException extends RuntimeException`，构造器 `(String message, java.util.concurrent.TimeoutException cause)`；`public final class WriteCapture`：包级 `void append(String chunk)`、`void observe(ChatResponse response)`（token 观测逻辑与 `WriterAgent.captureUsage` 同口径）、`public String text()`、`public long tokens()`；`WriterAgent` 新增包级构造器 `(LlmGateway, MessageWindowChatMemory, RagAdvisorFactory, Duration writeTimeout)`（公有构造器委托并传 `Duration.ofSeconds(180)`）；`public WriteResult write(WriterContext, Consumer<String>, WriteCapture)` 与 `public WriteResult rewrite(..., Consumer<String>, WriteCapture)`（capture 可为 null，行为与旧签名一致）；`static boolean isBlockTimeout(RuntimeException e)`：`e` 是 `IllegalStateException` 且 `e.getMessage()` 以 `"Timeout on blocking read"` 开头。

- [ ] **Step 1: 写失败测试**

```java
// WriterAgentResumeTest（桩构造）：mock LlmGateway；gateway.chatModel(ModelTask.PIPELINE) 返回 mock ChatModel，
// chatModel.stream(any(Prompt.class)) 返回 Flux.just(chunk("第一段。"), chunk("第二段。")).concatWith(Flux.never())。
// ChatResponse 桩（mock getResult/getOutput/getText）参考 WriterL2GatewayTest / CriticL2GatewayTest 既有写法。
// WriterContext 用真实类填充（chapterId=1L、bookId=1L、userInput 非空），mock MessageWindowChatMemory。

@Test void timeoutThrowsWriterTimeoutExceptionAndCaptureHoldsPartial() {
    var agent = new WriterAgent(gateway, memory, null, Duration.ofMillis(100));
    var capture = new WriteCapture();
    var ex = assertThrows(WriterTimeoutException.class,
            () -> agent.write(context, chunk -> { }, capture));
    assertInstanceOf(java.util.concurrent.TimeoutException.class, ex.getCause());
    assertEquals("第一段。第二段。", capture.text());
}

@Test void nonTimeoutFailurePropagatesUnchanged() {
    when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("conn refused")));
    var ex = assertThrows(RuntimeException.class, () -> agent.write(context, c -> { }, new WriteCapture()));
    assertEquals("conn refused", ex.getMessage());
    assertNotEquals(WriterTimeoutException.class, ex.getClass());
}
```

- [ ] **Step 2: 跑测试确认失败**：`cd lingmo-server; mvn test -Dtest=WriterAgentResumeTest`，期望编译失败（类不存在）。

- [ ] **Step 3: 实现**。`WriterTimeoutException`、`WriteCapture` 按接口块；`WriterAgent.doWrite` 末尾把 `blockLast(WRITE_TIMEOUT)` 包进 try/catch：`isBlockTimeout(e)` → `throw new WriterTimeoutException(e.getMessage(), new TimeoutException(e.getMessage()))`，否则 `throw e`。`doOnNext` 里在 `aggregated.append` 同处调 `capture.append(chunk)`（capture 非 null 时），在 `captureUsage(response, tokens)` 同处调 `capture.observe(response)`。

- [ ] **Step 4: 跑测试确认通过**：`mvn test -Dtest=WriterAgentResumeTest`，期望 PASS（含既有 `mvn test -Dtest=WriterL2GatewayTest` 不回归）。

- [ ] **Step 5: Commit**

```bash
git add lingmo-server/src/main/java/com/linpj/novel/create/agent/WriterTimeoutException.java lingmo-server/src/main/java/com/linpj/novel/create/agent/WriteCapture.java lingmo-server/src/main/java/com/linpj/novel/create/agent/WriterAgent.java lingmo-server/src/test/java/com/linpj/novel/create/agent/WriterAgentResumeTest.java
git commit -m "feat(pipeline): Writer 超时识别 WriterTimeoutException 与半截稿抓取器 WriteCapture"
```

### Task 2: continueDraft（首写/重写双变体）

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/agent/WriterAgent.java`
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/agent/WriterAgentResumeTest.java`（追加）

**Interfaces:**
- Consumes: Task 1 的 `WriteCapture`。
- Produces: `public WriteResult continueDraft(WriterContext context, String partial, long partialTokens, ReviewReport review, String draft, int round, Consumer<String> onChunk)`；`public static String trimToSentence(String partial)`——从末尾往回扫 200 字，命中 `。！？…\n` 截到其后，否则原样返回。

- [ ] **Step 1: 写失败测试（三个）**

```java
@Test void continueDraftAppendsPrefixAndContinuation() {
    when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("续写正文。")));
    var result = agent.continueDraft(context, "他站在门口。风吹进", 120L, null, null, 1, c -> { });
    assertEquals("他站在门口。" + "续写正文。", result.text());   // "风吹进"被裁剪，模型与最终稿都用裁剪前缀
    assertEquals(120L + capturedTokens, result.tokens());
}

@Test void continueDraftUserPromptCarriesPrefixAndConstraint() {
    // 用 ArgumentCaptor<Prompt> 抓 chatModel.stream 的 prompt，断言 user 文本包含
    // "【已生成正文（断点续写，不得重复）】"、"他站在门口。"，且不包含被裁掉的 "风吹进"
}

@Test void continueDraftRewriteRoundKeepsIssueList() {
    // review 传非 null ReviewReport（含一条 issue "节奏拖沓"），draft 传 "原稿正文"
    // 断言 user 文本同时包含 "责编审查问题清单"（buildRewritePrompt 复用）与 "断点续写，不得重复"
}
```

- [ ] **Step 2: 跑测试确认失败**（`mvn test -Dtest=WriterAgentResumeTest`，方法缺失编译失败）。

- [ ] **Step 3: 实现**。首写轮 user = `buildUserPrompt(context)` + `"\n\n【已生成正文（断点续写，不得重复）】\n" + trimmed + "\n\n"` + 续写硬约束段（"紧接上述断点继续写；不得重复已写内容，不得输出解释、标题或分隔符。直接输出后续正文。"）；重写轮 user = `buildRewritePrompt(context, draft, review, round)` + 同一段续写说明。system = `buildSystemPrompt(context)` 复用。记忆键 `conversationId(context) + ":cont"`。`doWrite` 复用（传 trimmed 给 userPrompt 的拼装、partialTokens+新增 tokens 计入结果）。

- [ ] **Step 4: 跑测试确认通过**。

- [ ] **Step 5: Commit**（`git add ...WriterAgent.java ...WriterAgentResumeTest.java; git commit -m "feat(pipeline): Writer 断点续写 continueDraft（首写/重写双变体）与 trimToSentence"`）

### Task 3: WriterRetryExecutor 同代续写 + partial-resume 开关

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/WriterRetryExecutor.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/config/PipelineFeatures.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/CandidateGate.java`（writeCandidate 传 ResumeOptions——若选择延后到 Task 4，此处仅改签名透传）
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/pipeline/WriterRetryExecutorTest.java`（追加）；`lingmo-server/src/test/java/com/linpj/novel/create/config/PipelineFeaturesTest.java`（追加）

**Interfaces:**
- Consumes: Tasks 1-2 的 `WriteCapture`、`continueDraft`、`trimToSentence`。
- Produces: `public record ResumeOptions(boolean enabled, String partialKey)`（嵌套于 `WriterRetryExecutor`，含 `public static final ResumeOptions DISABLED = new ResumeOptions(false, null)`）；`static final int MIN_PARTIAL_CHARS = 200`；新重载 `public WriterAgent.WriteResult writeWithRetry(WriterContext, ProgressEmitter, ReviewReport, String draft, CandidateJournal candidate, String node, ResumeOptions resume)`（旧重载全部委托传 `DISABLED`）。`PipelineFeatures` 新增 `private boolean partialResume = false;` + getter/setter，进 `asMap()`（键名 `partialResume`；请求级合并走既有 `merged()` 白名单）。

- [ ] **Step 1: 写失败测试（WriterRetryExecutorTest 追加，桩照既有 mock(WriterAgent.class) 模式）**

```java
// 便利桩：writer.write(any(), any(), any(WriteCapture.class)) 在 sink 收尾后向 capture 写入 250 字并 throw new RuntimeException("stream broke")

@Test void resumeOnInterruptAppendsContinuation()         // resume=ENABLED：continueDraft 返回("续写段",5) → result.text()==前缀+"续写段"；
                                                         // verify writer.write 1 次、continueDraft 1 次；emitter 先后收到 RevisionEvent 与前缀内容
@Test void resumeDisabledMatchesLegacyRetryBehavior()    // ResumeOptions.DISABLED → write 恰好 2 次、continueDraft 0 次、无额外 REVISION（对照现有 ordinaryFailureRetriesOnceThenSucceeds）
@Test void shortPartialFallsBackToFullRetry()            // capture 只写 50 字 → write 2 次、continueDraft 0 次
@Test void continueFailureFallsBackToRetryOnce()         // 首写中断(capture≥200)、continueDraft 抛 RuntimeException → 主链路再 write 1 次成功；write 共 2 次、continueDraft 1 次
@Test void candidatePersistPartialBeforeContinue()       // 候选路径（StubJournal 记录调用）：partialKey="h1" → journal.write(WRITING, 93, artifact含"partial":true, tokens=0, text=前缀, resumeInputHash="h1") 先于 continueDraft；
                                                         // continueDraft 经 journal.model("WRITING:1:h1:CONT", ...) 调用；成功后返回合并稿
@Test void persistFailureDoesNotMaskInterrupt()          // journal.write 抛 RuntimeException → 续写仍执行且成功
```

PipelineFeaturesTest 追加：`partialResumeDefaultsFalseAndMerges()`（默认 false；`merged(Map.of("partialResume", true))` 生效；未知键仍忽略）。

- [ ] **Step 2: 跑测试确认失败**。

- [ ] **Step 3: 实现**。在现有 `catch (Exception e)` 分支**前**插入续写逻辑：`e` 被捕获且 `resume.enabled() && candidate 语义分叉前`先取 `capture.text()`（capture 由 executor 在循环外创建并传入每次 write/rewrite 调用）；不含格或 `< MIN_PARTIAL_CHARS` → 落原逻辑；合格 → `prefix = WriterAgent.trimToSentence(...)`，候选链路且 `resume.partialKey() != null` 时 try/catch 落 `WRITING:93`（异常仅 WARN）。发 `emitter.emitStage(StageEvent.revision(WRITING, round))` + `emitter.emitContent(prefix)`，然后调续写（候选：`candidate.model(node+":CONT", () -> writerAgent.continueDraft(...))`；主链路：直调）。续写成功返回 `WriteResult`；失败按候选不重试/主链路 attempt++ 走原路径。续写内 `StreamSensitiveHitException` 不再续写，抛向既有处理。`regenerations/attempt` 语义：续写失败算一次 attempt（主链路），候选原样抛出。

- [ ] **Step 4: 跑测试确认通过**（含旧用例全过）。

- [ ] **Step 5: Commit**（`feat(pipeline): WriterRetryExecutor 断点续写分支与 partial-resume 特性开关`）

### Task 4: 候选链路接线（Gate/CheckpointStore/RoundRunner）

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/CandidateCheckpointStore.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/CandidateGate.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/CandidateRoundRunner.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/CreationPipelineService.java`（runCandidate → RoundRunner 传部署开关）
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/pipeline/CandidateRoundRunnerTest.java`、`CandidateCheckpointStoreTest`（或并入 RoundRunner 测试）追加

**Interfaces:**
- Consumes: Task 3 的 `ResumeOptions`、`MIN_PARTIAL_CHARS`。
- Produces: `CandidateCheckpointStore`：`static final int PARTIAL_DRAFT_ROUND = 93;`、`public String recoverPartialWriting(CreationPipelineService.CandidateJournal journal, String inputHash, int minChars)`（读 `journal.recover(WRITING, 93, inputHash)`，解析 `{"text","partial":true}`，校验 `textHash` 一致、长度 ≥ minChars，失败返回 null）。`CandidateGate`：`public WriterAgent.WriteResult resumeCandidateWriting(WriterContext, ProgressEmitter, String partial, String inputHash, CandidateSession candidate, int round)`（内部 `candidate.journal.model(node+":CONT", () -> writerAgent.continueDraft(ctx, partial, 0, null, null, round, sink))` → `DraftTextSanitizer.clean` → 空稿抛 `CandidateRejected` → `journal.write(WRITING, round, Map.of("text",...,"resume","partial"), tokens, text, inputHash)`）。`CandidateRoundRunner` 构造器新增 `boolean partialResume` 参数。

- [ ] **Step 1: 写失败测试**

```java
// CandidateRoundRunnerTest 追加（沿用现有 journal/candidate 桩模式）：
@Test void roundOneRecoversPersistedPartialAndContinues()  // journal.recover(WRITING,93,"h1") 预置含 250 字 text 的检查点 →
                                                           // resumeCandidateWriting 路径被采用：writerAgent.continueDraft 被调；产物 artifact 含 "resume":"partial"
@Test void roundBeyondOneNeverReadsPartialCheckpoint()      // round=2 起直接写作，verify journal.recover(eq(WRITING), eq(93), any()) never
@Test void shortPartialCheckpointNotRecovered()             // 预置 80 字断点 → recoverPartialWriting 返回 null → 走正常写作
@Test void disabledFlagSkipsRecoveryAndResume()             // partialResume=false → 不查断点；writeCandidate 收到 ResumeOptions.DISABLED
```

- [ ] **Step 2: 跑测试确认失败**。

- [ ] **Step 3: 实现**。`CandidateRoundRunner.runCandidateRounds` 在 round==1 且 `checkpointStore.recoverWriting(...) == null` 时追加设计 §5.4 的恢复片段；`CandidateGate.writeCandidate` 的 `writeWithRetry` 调用改为传 `new ResumeOptions(partialResume, inputHash)`（`partialResume` 由 RoundRunner 字段提供；Gate 构造器加 `boolean partialResume` 或经参数逐层传——按现有构造器注入风格选参数注入）。`CreationPipelineService.runCandidate` 把 `pipelineFeatures.isPartialResume()`（部署值）注入 RoundRunner。

- [ ] **Step 4: 跑测试确认通过**（含 `CandidateGateTest`、`CandidateReviewerTest` 等既有套件）。

- [ ] **Step 5: Commit**（`feat(pipeline): 候选链路断点落盘/恢复接线（WRITING:93，仅第 1 轮）`）

### Task 5: 主链路透传（FAST/STANDARD/REFINED/PRECISE）

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/WriterCriticLoop.java`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/pipeline/ModeOrchestrator.java`
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/pipeline/WriterCriticLoopTest.java`、`ModeOrchestratorTest.java` 追加

**Interfaces:**
- Consumes: Task 3 的 `ResumeOptions`。
- Produces: `WriterCriticLoop.writeFirstDraft(PipelineRequest, Long, ProgressEmitter, WriterContext, Map<String, Boolean> features)`（新增尾参；内部 `writeWithRetry(..., new ResumeOptions(Boolean.TRUE.equals(features.get("partialResume")), null))`）；`rewriteLoop` 内 `writeWithRetry` 调用点（:195）同样按 features 构造 ResumeOptions；`ModeOrchestrator.runFast` 增加 `Map<String, Boolean> features` 参数并由 `execute` 统一传入（FAST 也获得续写能力；L2 自主路径调用点同步加参）。

- [ ] **Step 1: 写失败测试**：`WriterCriticLoopTest` 追加 `partialResumeFeatureReachesExecutor()`——用真实 `WriterRetryExecutor`（非 mock，streamSafetyGate=null）+ mock WriterAgent：`write(any(),any(),any())` 首调填 capture≥200 字后抛错、`continueDraft` 返回后文；features 含 `partialResume=true` → 断言 continueDraft 被调用一次；`partialResumeFeatureOffKeepsLegacy()` → 不调用。`ModeOrchestratorTest` 补 `runFastReceivesFeatures()`（或并入 Fast 路径既有用例的参数更新）。

- [ ] **Step 2: 跑测试确认失败**。

- [ ] **Step 3: 实现**（按接口块改签名与调用点；PRECISE 双稿 `writeVariant` 直调不动）。

- [ ] **Step 4: 跑测试确认通过**。

- [ ] **Step 5: Commit**（`feat(pipeline): 主链路 partialResume 特性透传（FAST/STANDARD/REFINED/PRECISE 重写轮）`）

### Task 6: 超时分类冒烟（BookModelFailure）

**Files:**
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/bookcreation/BookModelFailureTest.java`（追加）
- Modify（仅当 RED 证明需要）: `lingmo-server/src/main/java/com/linpj/novel/create/bookcreation/BookModelFailure.java`

**Interfaces:**
- Consumes: Task 1 的 `WriterTimeoutException`。

- [ ] **Step 1: 写失败测试**：`classifyWriterTimeoutIsRetryableTimeout()` 断言 `BookModelFailure.classify(new WriterTimeoutException("Timeout on blocking read for 180 s", new TimeoutException(...)))` → `Kind.TIMEOUT` 且 retryable；`classifyPlainIllegalStateStaysResponse()` 断言 `classify(new IllegalStateException("boom"))` 仍为 `Kind.RESPONSE`。

- [ ] **Step 2: 跑测试确认失败**（若 classify 已沿 cause 链识别 `TimeoutException` 则此测试直接绿——那说明不需要改生产代码，记录后跳过 Step 3）。

- [ ] **Step 3（条件）: 实现**——仅在 Step 2 红时：classify 补 `WriterTimeoutException`/cause 链匹配，归 `TIMEOUT`。

- [ ] **Step 4: 跑测试确认通过**。

- [ ] **Step 5: Commit**（`test(book-creation): WriterTimeoutException 归 TIMEOUT 可重试分类用例`，或含实现则 `fix(book-creation): ...`）

### Task 7: 租约与心跳修复

**Files:**
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/bookcreation/BookChapterExecutionService.java:112-119`
- Modify: `lingmo-server/src/main/java/com/linpj/novel/create/bookcreation/BookLeaseHeartbeat.java`
- Test: `lingmo-server/src/test/java/com/linpj/novel/create/bookcreation/BookLeaseHeartbeatTest.java`（追加）；Create `lingmo-server/src/test/java/com/linpj/novel/create/bookcreation/BookChapterExecutionRenewTest.java`

**Interfaces:**
- Produces: `BookChapterExecutionService.renew(Work)` 不再调用 `executions.lockChapterAdmission()`（claim 路径保留）。`BookLeaseHeartbeat` 公有构造器改为 `@Autowired BookLeaseHeartbeat(@Value("${novel.book-creation.heartbeat-threads:8}") int threads)`（钳制 `Math.max(2, threads)`），保留包级 `(ScheduledExecutorService)` 测试构造器。

- [ ] **Step 1: 写失败测试**：`BookChapterExecutionRenewTest.renewDoesNotTakeAdmissionLock()`——mock `BookCreationExecution`/`BookChapterExecutionMapper`/其余构造器依赖（先读 `lock(work)` 私有方法把涉及的 mapper 调用桩为合法返回），构造 `Work`，调用 `renew`，`verify(executions, never()).lockChapterAdmission()` 且 `verify(storage).renew(...)`。`BookLeaseHeartbeatTest` 追加 `configuredThreadCount()`——以行为断言（并发提交 N 个阻塞任务观察并行度）或反射读取池大小。

- [ ] **Step 2: 跑测试确认失败**。

- [ ] **Step 3: 实现**（删一行 + 心跳池参数化；线程名前缀不变）。

- [ ] **Step 4: 跑测试确认通过**（含既有 BookLeaseHeartbeatTest 全量）。

- [ ] **Step 5: Commit**（`perf(book-creation): 续约不再抢准入锁；心跳线程池可配（默认 8）`）

### Task 8: 全量回归

**Files:** 无新增（只跑验证 + 补漏）。

- [ ] **Step 1: 后端全量**：`cd lingmo-server; mvn test`——期望：全绿，总数 ≥ 1453 + 本计划新增用例数；无 Skip 增减（仍为 3 个真实模型冒烟）。
- [ ] **Step 2: 开关关闭回归口径**：确认 `PipelineFeatures` 默认 false 未被任何 `application*.yml` 覆盖（grep `partial-resume`，应零命中）。
- [ ] **Step 3: 证据落盘**：执行输出（含汇总行）存 `_superpowers/evidence/partial-resume/GREEN_full_suite.txt`，RED→GREEN 证据按 Task 分别落 `_superpowers/evidence/partial-resume/`。
- [ ] **Step 4: 汇报变更清单**（文件 ×  行级摘要），等待用户确认推送；用户确认后 `git push origin feat/ai-agent-hardening`。

---

## Self-Review 记录

- Spec 覆盖：§5.1→Task 1/6；§5.2→Task 1/2；§5.3→Task 3；§5.4→Task 4；§5.5→Task 7；§5.6→Task 3/5；§5.7 事件与日志→Task 3 实现步骤（REVISION+前缀下发、WARN 日志字段在续写分支内完成）；§5.8 矩阵→Review Focus 1-6 对应测试；§6 验收 1-2→Task 1/6，3-4→Task 3，5→Task 4，6→Task 4，7→Task 7，8→Task 8。Manifest 落库与缓存度量属上下文工程方案（另一 spec），不在本计划。
- 类型一致性：`ResumeOptions` 定义于 Task 3、消费于 Task 4/5 同一签名；`PARTIAL_DRAFT_ROUND=93` 仅在 `CandidateCheckpointStore` 定义；`trimToSentence` 为 `WriterAgent` 公有静态、executor/gate 复用。
- 已知留白（执行时可自行决断，不改外部契约）：续写硬约束段逐字措辞、`continueDraft` 的 token 观测在网关不回传 usage 时的估算兜底（沿用 `estimateTokens` 口径）、`BookChapterExecutionRenewTest` 对私有 `lock(work)` 的桩细节。
