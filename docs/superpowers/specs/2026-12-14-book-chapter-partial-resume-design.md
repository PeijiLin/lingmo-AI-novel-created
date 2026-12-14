# 整书章节「断点续写 + 故障路径修复」设计

日期：2026-12-14 · 状态：待批准 · 作者：星辰（与 HL 确认）

## 1. 意图与为什么

整书一键出整本时，作者反馈三件事：

1. 一章生成很久，token 消耗大；
2. 一旦“卡住”，只能从头重写；
3. 生成过程看不到动态、界面卡顿。

本次只解决第 2 件事在**整书任务链**上的根因；第 1、3 件事分别排二期（段落级定向修订）与三期（SSE/前端）。

现状证据（详见 `_superpowers/evidence/perf-chapter-generation/baseline-notes.md`）：

- 写作单次调用 180s 硬超时，`blockLast` 抛的 `IllegalStateException` 被 `BookModelFailure.classify` 判成 `RESPONSE`（不可重试），整章直接失败；
- 主链路超时后由 `WriterRetryExecutor` 整章重试，已流出的正文全部丢弃；
- 检查点只在**整个写作节点成功后**落盘，中断的半截稿没有存续载体；
- 租约续约抢全局准入锁、心跳池只有 2 线程，DB 抖动会让租约过期，章节被另一实例从头重算。

目标：超时/中断后，无论同一次执行还是下一次重试，都**从断点继续写**，而不是重烧一整章。

## 2. 目标 / 非目标 / 反目标

**目标**

- 超时或流中断时，已有正文不丢：同代内立即续写；跨代（defer/重投）从落盘断点续写。
- 超时按可重试的 `TIMEOUT` 处理，走既有 5/15/45 秒退避，不再判成不可重试的 `RESPONSE`。
- 续写稿通过原有的 Critic、确定性规则、终稿安全门全部门禁；不新增绕过点。
- 消除“续约抢准入锁 → 租约过期 → 整章重算”这条重复烧钱路径。
- 续写行为挂在 `novel.pipeline.features.partial-resume`（默认 false）；关闭时不进入任何续写分支（超时分类修复除外，见 §5.1、§5.8）。

**非目标（本次不做）**

- 段落级定向修订（重写只输出问题段落）——二期，独立开关。
- SSE 事件合并、前端增量渲染、静默阶段心跳——三期。
- 按大纲场景分段生成（方案 C）——远期。
- Critic / Polisher 的中断续写（本次只做 Writer）。
- **PRECISE 双稿首轮**（`writeVariant` 直调，不经 `writeWithRetry`）：本期不覆盖；整书只有章卡 `qualityMode=PRECISE` 才走这条，命中时保持现状。

**反目标**

- 为了续写而放宽任何安全/规则/评审门禁。
- 让续写在质量上没有回退路径：续写失败必须能退回整章重写。

## 3. 约束

- 整书链路是主战场，但主流水线（工作台同步）与候选链路共用 `WriterRetryExecutor`，改动不能破坏主链路语义。
- 候选链路的失败分类发生在 `BookModelCalls.execute`（`CandidateJournal.model` 内部），**任何在 `writeWithRetry` 内抛出的异常都会先被它包成 `BookModelFailure`**，半截稿必须靠就地抓取、不能靠异常类型传递。
- 不改数据库表结构：断点复用现有 `creation_stage_artifact` + `novel_node_checkpoint`。
- 开关默认关闭；关闭时既有 1434 个后端测试必须全绿，且除超时分类外行为不变。
- 只在用户明确说“提交”时才 git commit（仓库约定）。

## 4. 方案比较

| 方案 | 做法 | 取舍 |
|---|---|---|
| **A（选定）** | 超时分类修复 + 租约心跳修复 + 半截稿续写（同代内 + 跨代第 1 轮，开关控制） | 直接命中“卡住不重来”；改动约 9 个文件；续写接缝是唯一质量风险，有门禁与回退兜底 |
| B | 只修超时分类与心跳 | 一天完成、零质量风险；但超时后仍整章重来，时间与 token 仍翻倍 |
| C | 按大纲场景分段生成，逐段检查点 | 收益最大、天然支持段落级修订，但动 Writer prompt 结构、Critic 粒度、伏笔记账顺序，1-2 周量级 |

选 A：它是 B 的超集，且不触碰生成结构；C 留作三期。

## 5. 设计

### 5.1 超时识别（不受开关控制）

`WriterAgent` 新增包级异常 `WriterTimeoutException extends RuntimeException`，只在“阻塞等待超时”时抛：

```java
// doWrite 末尾
try {
    spec.stream().chatResponse().doOnNext(...).blockLast(writeTimeout);
} catch (RuntimeException e) {
    if (isBlockTimeout(e)) {
        throw new WriterTimeoutException(e.getMessage(), new TimeoutException(e.getMessage()), capture);
    }
    throw e;   // 其他异常原样透传（行为与现状一致）
}
```

- `isBlockTimeout`：`IllegalStateException` 且消息以 `Timeout on blocking read` 开头。
- `WRITE_TIMEOUT` 由静态常量改为实例字段，新增包可见构造器注入 `Duration`（默认 180s），供测试用短超时。
- `BookModelFailure.classify` 沿 cause 链命中 `TimeoutException` → `TIMEOUT`（retryable=true），走既有 `defer` + 5/15/45 秒退避。
- 该修复**不受 `partial-resume` 开关控制**：它只是纠正“超时被当成不可重试响应”的误判，与续写无关。

### 5.2 半截稿抓取器（解决“异常到不了写入口”的问题）

新增 `agent/WriteCapture`（可变持有器）：

```java
public final class WriteCapture {
    private final StringBuilder text = new StringBuilder();
    private final AtomicLong tokens = new AtomicLong();
    void append(String chunk); void observeUsage(ChatResponse r);
    public String text(); public long tokens();
}
```

`WriterAgent` 增加重载：

```java
public WriteResult write(WriterContext ctx, Consumer<String> onChunk, WriteCapture capture)
public WriteResult rewrite(WriterContext ctx, String draft, ReviewReport review, int round,
                           Consumer<String> onChunk, WriteCapture capture)
public WriteResult continueDraft(WriterContext ctx, String partial, long partialTokens,
                                 ReviewReport review, String draft, int round, Consumer<String> onChunk)
```

- `doWrite` 在 `doOnNext` 里把 chunk 与 usage 同步写入 `capture`（capture 可为 null，旧签名行为不变）。
- 即使流最终抛异常，`capture` 里已是中断前的正文与已观测 token。
- `continueDraft` 的 prompt：
  - 首写轮：`buildUserPrompt(context)` + `【已生成正文（断点续写，不得重复）】` + 已裁剪前缀 + 续写硬约束段；
  - 重写轮（`review != null`）：`buildRewritePrompt(context, draft, review, round)` + 同一段续写说明——**必须保留“只改问题段落、不得改情节”的修订约束**，否则接缝会破坏修订意图。
- 返回 `WriteResult(trimmedPrefix + continuation, partialTokens + newTokens)`。

### 5.3 同代内续写（WriterRetryExecutor）

`writeWithRetry` 增加可选参数 `String partialKey`（候选链路传写作输入指纹 `inputHash`；主链路传 null）与 `Boolean resumeOverride`（主链路取请求级开关；候选链路传 null = 部署值）。

流程（在现有 `catch` 链前插入，不改变原有异常分支）：

1. 捕获任何 `Exception e` 后，先看 `capture.text()`：
   - 开关关 / partial 为空 / 长度 < `MIN_PARTIAL_CHARS`（200）→ 走原逻辑（主链路重试 1 次；候选链路原样抛出）。
   - 合格 → 取 `trimToSentence(partial)` 作为前缀。
2. 候选链路且 `partialKey != null` 且尚未落盘过：先落断点（§5.4），失败只 WARN。
3. 通知客户端：`REVISION(WRITING, round)` + 下发裁剪前缀（前端按既有整稿替换语义重置缓冲）。
4. 调续写：
   - 候选链路：`candidate.model(node + ":CONT", () -> writerAgent.continueDraft(...))`——必须走 `journal.model`，否则整书额度预留与成本台账漏记。
   - 主链路：直接 `writerAgent.continueDraft(...)`。
5. 续写成功 → 返回合并稿（后续正常落检查点/artifact，候选产物带 `resume="partial"`）。
6. 续写失败 → 抛出该次失败（候选链路是 `BookModelFailure`，由 worker 走 defer；主链路进入原有重试 1 次整章重写）。
7. 续写只尝试一次；续写中命中 `StreamSensitiveHitException` → 放弃续写，走既有“截断重生成”路径。

### 5.4 跨代续写（只做第 1 轮）

- 落盘：候选链路第 1 轮中断时，`journal.write(WRITING, PARTIAL_DRAFT_ROUND=93, {"text": prefix, "partial": true}, 0, prefix, partialKey)`。
  - node_id 自然为 `WRITING:93`；`tokens` 记 0（token 计入合并结果口径，避免重复计费）。
  - `partialKey` 就是第 1 轮输入指纹（`writingInputHash(rewriteSource?.text(), authorFeedback)`），下一次 claim 时可由快照重建，因此能命中。
- 恢复：`CandidateRoundRunner` 只在 `round == 1` 且整节点检查点未命中时，追加：

```java
String partial = checkpointStore.recoverPartialWriting(candidate.journal, inputHash, MIN_PARTIAL_CHARS);
if (partial != null && partialResumeEnabled) {
    var written = candidateGate.resumeCandidateWriting(writerContext, emitter, partial,
            inputHash, candidate, round);
}
```

- `recoverPartialWriting` 内部同样校验 `MIN_PARTIAL_CHARS` 与文本指纹。
- 重写轮（round > 1）只做同代内续写，不跨代：其输入含内存中的原稿与评审报告，跨代无法重建指纹。**这是明确取舍，不是遗漏**。
- 主链路无 generation 概念，不做跨代落盘。

### 5.5 租约与心跳

- `BookChapterExecutionService.renew` 删除 `executions.lockChapterAdmission()`，只保留 `lock(work)` + `storage.renew(...)`。理由：准入锁只在 claim（开新章）时需要，续约不改变准入名额。
- `BookLeaseHeartbeat` 心跳线程池大小改为配置：`novel.book-creation.heartbeat-threads`（默认 8，最小 2），原包可见构造器保留供测试。
- 续约周期与租约时长不变（15s / 120s）。

### 5.6 开关

- `PipelineFeatures` 新增 `partialResume`（`novel.pipeline.features.partial-resume`，默认 false），进入 `asMap()` 与请求级覆盖合并。
- 主链路：`WriterCriticLoop` 把 `features.get("partialResume")` 作为 `resumeOverride` 传入（含 FAST 路径：`writeFirstDraft` 内部走 `writeWithRetry`）。
- 候选链路：部署值（不读请求覆盖），经 `CreationPipelineService.runCandidate` → `CandidateRoundRunner` → `CandidateGate` → `writeWithRetry` 传入。
- 超时识别（§5.1）不读开关。

### 5.7 事件与可观测

- 续写开始：`REVISION(WRITING, round)` + 裁剪前缀一次性下发。
- 日志（WARN，带 taskId/chapterKey/node）：中断、已生成字数、续写补写字数、`resume=partial|full`、落盘成功/失败。
- 候选正常写作产物带 `resume:"partial"` 标记，供事后按标记抽检续写稿质量。
- 不做新指标（避免为一次性观测引入依赖）。

### 5.8 失败与降级矩阵

| 场景 | 开关关 | 开关开 |
|---|---|---|
| 超时（无正文） | 超时→`TIMEOUT` defer/重试（新分类） | 同左 |
| 超时，正文 < 200 字 | 超时→`TIMEOUT` defer/重试 | 同左 |
| 超时，正文 ≥ 200 字，续写成功 | 整章重试/重投 | 断点续写完成同一稿 |
| 续写再次失败 | — | 候选：落断点 + 该次失败 defer；主链路：整章重试 1 次 |
| 非超时失败（限流/上游/鉴权） | 现状分类 | 现状分类；有半截稿且开关开时同样尝试续写 |
| 流式安全拦截 | 截断重生成 | 同左（不续写） |

## 6. 验收测试（先 RED 后 GREEN）

1. `WriterAgentTest`：短超时（100ms）+ 先发 5 个 chunk 再挂起的 ChatModel → 抛 `WriterTimeoutException`；`capture.text()` 等于已发 chunk。
2. `BookModelFailureTest`：`classify(WriterTimeoutException)` → `Kind.TIMEOUT`（retryable）；旧的 `IllegalStateException` 非超时消息仍归 `RESPONSE`。
3. `WriterRetryExecutorTest`（主链路）：mock `WriterAgent`，首调写入 capture 后抛异常，`continueDraft` 返回后文 → 断言 `continueDraft` 调一次、返回拼接稿、SSE 收到 `REVISION` 后跟前缀。
4. 开关关：同 3 输入 → `write` 调两次、`continueDraft` 零调用、无 REVISION。
5. `WriterRetryExecutorTest`（候选链路）：mock journal + `BookModelFailure` 首调 → 断言续写走 `journal.model(node+":CONT")`、先落 `WRITING:93`、续写失败时抛出的仍是 `BookModelFailure`。
6. `CandidateRoundRunnerTest`：预置 `WRITING:93` 断点（round=1，指纹一致）→ 采用续写；round>1 时不再查断点。
7. `BookLeaseHeartbeatTest`：按配置线程数构造，断言池大小；`BookChapterExecutionService` 续约测试 mock 断言不调用 `lockChapterAdmission`。
8. 回归：`cd lingmo-server && mvn test` 全绿（基线 1434 tests）；开关关闭时无续写分支。

## 7. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 续写接缝文风断裂 | 截到句末再续；续写稿照过 Critic/规则/终稿安全门；开关可一键回退；产物带 `resume=partial` 可抽检 |
| 重写轮续写破坏修订约束 | `continueDraft` 重写变体复用 `buildRewritePrompt`，保留问题清单与硬约束 |
| token 重复计数 | 合并结果 = 断点前已观测 + 续写新增；断点检查点 tokens 记 0 |
| 落断点写库失败掩盖原始异常 | 落盘包 try/catch，失败只 WARN，不改变原异常 |
| 续写调用漏计费 | 候选链路必须经 `journal.model`；测试 5 覆盖 |
| 删除准入锁导致开章超并发 | claim 仍持准入锁；`max-parallel-chapters` 语义不变 |
| 开关关闭时行为漂移 | 除超时分类外无分支；测试 4、8 覆盖 |

## 8. 留给实施者的决定

- 续写 prompt 的具体措辞与 `trimToSentence` 的边界（可微调，不影响外部契约）。
- `MIN_PARTIAL_CHARS` 取值（建议 200；做成配置更佳）。
- 日志字段名与格式（保持可 grep 即可）。
- 是否为续写补一个 Micrometer 计数（默认不做）。

## 9. 变更面（预计）

- 新增：`agent/WriteCapture.java`、`agent/WriterTimeoutException.java`
- 修改：`agent/WriterAgent.java`（capture + 超时识别 + continueDraft）、`pipeline/WriterRetryExecutor.java`（续写分支与 partialKey）、`pipeline/WriterCriticLoop.java`（开关透传）、`pipeline/CandidateGate.java`（resumeCandidateWriting）、`pipeline/CandidateRoundRunner.java`（第 1 轮恢复）、`pipeline/CandidateCheckpointStore.java`（recoverPartialWriting）、`pipeline/CreationPipelineService.java`（候选入口传开关）、`config/PipelineFeatures.java`、`bookcreation/BookModelFailure.java`（识别 `WriterTimeoutException`）、`bookcreation/BookChapterExecutionService.java`、`bookcreation/BookLeaseHeartbeat.java`
- 测试：上表 8 组，加现有套件回归
- 无 SQL 迁移
