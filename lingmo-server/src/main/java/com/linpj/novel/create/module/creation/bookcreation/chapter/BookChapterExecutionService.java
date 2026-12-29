package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateOutcome;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateCheckpoint;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/** 书籍章节执行服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookChapterExecutionService {
    private static final Logger log = LoggerFactory.getLogger(BookChapterExecutionService.class);
    /** KIND */
    static final CreationTaskKind KIND = CreationTaskKind.BOOK_CHAPTER;
    /** 书籍章节执行数据访问接口 */
    private final BookChapterExecutionMapper storage;
    /** 输入 */
    private final BookCreationContextService inputs;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 作者请求 */
    private final AuthorRequestService authorRequests;
    /** 依赖 */
    private final com.linpj.novel.create.module.creation.mapper.BookDependencyMapper dependencies;
    /** 成本账本服务 */
    private final com.linpj.novel.create.module.creation.service.CostLedgerService costLedgerService;
    /** 用户模型引用解析（setter 注入；缺位时台账按平台模型名记账，与改造前一致） */
    private BookModelRefResolver modelRefs;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时不发布） */
    private BookRunEventPublisher eventPublisher;

    public BookChapterExecutionService(BookChapterExecutionMapper storage, BookCreationContextService inputs,
                                       BookCreationExecution executions, BookRunWakeup wakeup,
                                       AuthorRequestService authorRequests,
                                       com.linpj.novel.create.module.creation.mapper.BookDependencyMapper dependencies,
                                       com.linpj.novel.create.module.creation.service.CostLedgerService costLedgerService) {
        this.storage = storage;
        this.inputs = inputs;
        this.executions = executions;
        this.wakeup = wakeup;
        this.authorRequests = authorRequests;
        this.dependencies = dependencies;
        this.costLedgerService = costLedgerService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModelRefs(BookModelRefResolver modelRefs) {
        this.modelRefs = modelRefs;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /** 绑定记录类 */
    public record Binding(long runId, UUID chapterKey, int attempt, long snapshotId, String fingerprint) {
        /** 有效 */
        boolean valid() {
            return runId > 0 && chapterKey != null && attempt > 0 && snapshotId > 0
                    && fingerprint != null && fingerprint.matches("[a-f0-9]{64}");
        }
    }

    record Work(BookExecutionClaim claim, Binding binding, BookCreationSnapshot snapshot) {}

    /** M5 supplies the run item and the next attempt. The same attempt returns the original task and snapshot. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public long dispatch(long runId, UUID chapterKey, int attempt) {
        Objects.requireNonNull(chapterKey, "chapterKey");
        var item = inputs.lockConfirmedItem(runId, chapterKey);
        if (item == null || attempt <= 0) {
            throw conflict("未找到任务范围内的已确认章卡");
        }
        if (item.attempt() == attempt && item.executionTaskId() != null) {
            var bound = parse(storage.chapterParams(item.executionTaskId()));
            if (bound.runId() == runId && chapterKey.equals(bound.chapterKey()) && bound.attempt() == attempt) {
                return item.executionTaskId();
            }
            throw conflict("候选尝试与现有任务绑定冲突");
        }
        if (attempt != (long) item.attempt() + 1
                || (item.executionTaskId() != null && storage.unfinished(item.executionTaskId()))) {
            throw conflict("上一候选尝试尚未结束或尝试序号无效");
        }
        var frozen = inputs.freeze(item);
        var binding = new Binding(runId, chapterKey, attempt, frozen.id(), frozen.fingerprint());
        // L6：按冻结章卡的提档模式登记子任务质量（费用按章独立可视化归集到该任务）。
        var chapterMode = inputs.load(frozen.id(), frozen.fingerprint(), runId, chapterKey,
                item.bookId(), item.planId()).effectiveMode();
        long taskId = executions.enqueue(item.planId(), runId, KIND, chapterMode,
                "book-chapter:" + runId + ":" + chapterKey + ":" + attempt, binding);
        if (storage.bindAttempt(runId, chapterKey.toString(), item.attempt(), attempt, taskId) != 1) {
            throw conflict("候选尝试已变化");
        }
        return taskId;
    }

    /** 声明 */
    BookExecutionClaim claim(long taskId) {
        return executions.claim(taskId, KIND);
    }

    /** 加载 */
    Work load(BookExecutionClaim claim) {
        var binding = parse(claim.params());
        if (!Objects.equals(claim.runId(), binding.runId())) {
            throw conflict("候选任务与快照所属父任务不匹配");
        }
        var snapshot = inputs.load(binding.snapshotId(), binding.fingerprint(), binding.runId(), binding.chapterKey(),
                claim.bookId(), claim.planId());
        return new Work(claim, binding, snapshot);
    }

    /** 续约只锁本任务租约行：准入锁仅在 claim（开新章）时需要，续约抢它只会串行化并放大过期风险 */
    @Transactional
    public void renew(Work work) {
        lock(work);
        if (storage.renew(work.claim().taskId(), work.claim().generation()) != 1) {
            throw new BookLeaseLost();
        }
    }

    /** 记录 */
    @Transactional
    public void record(Work work, StageCode stage, int round, Object artifact, long tokens, String checkedText,
                       String resumeInputHash) {
        lock(work);
        var claim = work.claim();
        int usage = (int) Math.max(0, Math.min(Integer.MAX_VALUE, tokens));
        String fingerprint = work.binding().fingerprint();
        if (storage.insertArtifact(claim.taskId(), claim.generation(), fingerprint, stage.name(), round,
                JsonUtil.toJson(artifact), usage) != 1) {
            throw new IllegalStateException("候选阶段产物未写入");
        }
        if (checkedText != null && storage.upsertCheckpoint(claim.taskId(), claim.generation(), fingerprint,
                stage.name() + ":" + round, BookCreationSnapshot.fingerprint(JsonUtil.toJson(checkedText)),
                resumeInputHash, usage) != 1) {
            throw new IllegalStateException("候选检查点未写入");
        }
        // CONTEXT 清单只是观测产物：不改任务 current_stage、不重复记账（其余阶段维持既有记账语义）
        if (stage != StageCode.CONTEXT && storage.recordStage(claim.taskId(), stage.name(), usage) != 1) {
            throw new BookLeaseLost();
        }
        if (stage != StageCode.CONTEXT) {
            publishStage(work, stage.name(), "COMPLETED", round);
        }
    }

    /** 检查点 */
    @Transactional
    public CandidateCheckpoint checkpoint(Work work, StageCode stage, int round, String inputHash) {
        if (work.claim().generation() <= 1) {
            return null;
        }
        lock(work);
        var saved = storage.checkpoint(work.claim().taskId(), work.claim().generation(), work.binding().fingerprint(),
                stage.name(), round, stage.name() + ":" + round, inputHash);
        return saved == null ? null : new CandidateCheckpoint(saved.artifact(), saved.checkedHash());
    }

    /** 已记录令牌 */
    long recordedTokens(Work work) {
        return work.claim().generation() > 1 ? storage.recordedTokens(work.claim().taskId()) : 0L;
    }

    /** 完成 */
    @Transactional
    public void finish(Work work, CandidateOutcome outcome) {
        lock(work);
        var claim = work.claim();
        var binding = work.binding();
        var result = outcome.result();
        if (ChapterText.isEmpty(result.text()) || result.reviewReport() == null
                || (result.safetyDisposition() != SafetyDisposition.PASSED
                && result.safetyDisposition() != SafetyDisposition.REPAIRED)) {
            throw new IllegalArgumentException("候选终稿不可交付");
        }
        if (storage.insertCandidate(binding.runId(), binding.chapterKey().toString(), binding.attempt(),
                claim.taskId(), binding.snapshotId(), result.text(), JsonUtil.toJson(result.reviewReport())) != 1) {
            throw new IllegalStateException("候选终稿未写入");
        }
        recordDependencies(work);
        var usage = outcome.usage();
        if (storage.recordUsage(claim.taskId(), outcome.degraded(), usage.getElapsedMs()) != 1) {
            throw new BookLeaseLost();
        }
        executions.complete(claim.taskId(), KIND, claim.generation(), result);
        ledgerCost(claim, effectiveModeOf(work));
        // A4：重放过的作者答复在任务成功时消费（与候选写入同事务）。
        authorRequests.consumeForTask(claim.taskId());
        wakeup.afterChild(binding.runId(), claim.taskId());
        publishChapterDone(work, "READY", null, ChapterText.countWords(result.text()));
    }

    /**
     * L3 依赖落账：本章候选依赖的最邻近前序候选、证据来源与规划版本。
     * 以章序为依赖主体（候选换版不改变依赖身份），重复执行按主体重建。
     */
    private void recordDependencies(Work work) {
        var snapshot = work.snapshot();
        if (snapshot == null) {
            return;
        }
        long runId = work.binding().runId();
        int ordinal = snapshot.ordinal();
        dependencies.deleteForDependent(runId, "CHAPTER", ordinal);
        var prior = snapshot.priorCandidates() == null ? List.<BookCreationSnapshot.PriorCandidate>of()
                : snapshot.priorCandidates();
        int previous = prior.stream().mapToInt(BookCreationSnapshot.PriorCandidate::ordinal).max().orElse(0);
        if (previous > 0) {
            insertDependency(runId, ordinal, "CHAPTER", "chapter:" + previous, previous, null);
        }
        var evidence = snapshot.evidence() == null ? List.<BookCreationSnapshot.Evidence>of() : snapshot.evidence();
        // WIKI 边记录引用时的页版本（L3）：页版本变化 ⇒ 依赖该页的后章候选可能已过时。
        evidence.stream().filter(item -> item.pageId() != null)
                .collect(java.util.stream.Collectors.toMap(
                        BookCreationSnapshot.Evidence::pageId,
                        item -> item.sourceVersion() == null ? "" : item.sourceVersion(),
                        (first, ignored) -> first))
                .forEach((pageId, version) -> insertDependency(runId, ordinal, "WIKI", "wiki:" + pageId, null,
                        version.isBlank() ? null : JsonUtil.toJson(java.util.Map.of("sourceVersion", version))));
        evidence.forEach(item -> insertDependency(runId, ordinal, "EVIDENCE",
                item.kind() + ":" + item.id(), item.chapterOrdinal(), null));
        insertDependency(runId, ordinal, "PLAN", "plan:" + snapshot.planId() + ":" + snapshot.planVersion(), null, null);
    }

    /** 插入依赖 */
    private void insertDependency(long runId, int ordinal, String sourceKind, String sourceId,
                                  Integer sourceOrdinal, String detail) {
        dependencies.insert(new com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.NewDependency(
                runId, "CHAPTER", ordinal, sourceKind, sourceId, sourceOrdinal, detail));
    }

    /** A4：章内 ask_human 停车——持久化作者请求并主动过期租约（恢复走答复接口重开）。 */
    @Transactional
    public void suspend(Work work, BookAgentStrictOutcomes.WaitingAuthorException waiting) {
        lock(work);
        var claim = work.claim();
        var binding = work.binding();
        authorRequests.createFromChapter(binding.runId(), claim.taskId(), binding.chapterKey().toString(),
                binding.attempt(), binding.snapshotId(), waiting);
        executions.expireLease(claim);
    }

    /** 拒绝 */
    @Transactional
    public void reject(Work work, String reason) {
        lock(work);
        if (!rejectInvalid(work.claim(), reason)) {
            throw new BookLeaseLost();
        }
        authorRequests.consumeForTask(work.claim().taskId());
        publishChapterDone(work, "NEEDS_ATTENTION", null, 0);
    }

    /** 模型失败的 */
    @Transactional
    public void modelFailed(Work work, BookModelFailure failure) {
        lock(work);
        var claim = work.claim();
        if (failure.scheduledAt() != null) {
            executions.defer(claim, KIND, failure);
        } else {
            if (!executions.fail(claim.taskId(), KIND, claim.generation(), failure.getMessage(), failure.kind().name())) {
                throw new BookLeaseLost();
            }
            ledgerCost(claim, effectiveModeOf(work));
            wakeup.afterChild(work.binding().runId(), claim.taskId());
            publishChapterDone(work, "FAILED", null, 0);
        }
    }

    /** 拒绝无效 */
    @Transactional
    public boolean rejectInvalid(BookExecutionClaim claim, String reason) {
        boolean failed = executions.fail(claim.taskId(), KIND, claim.generation(), reason);
        if (failed && claim.runId() != null) {
            ledgerCost(claim, CreationMode.STANDARD);
            wakeup.afterChild(claim.runId(), claim.taskId());
        }
        return failed;
    }

    /** effective模式 */
    private CreationMode effectiveModeOf(Work work) {
        return work == null || work.snapshot() == null ? CreationMode.STANDARD : work.snapshot().effectiveMode();
    }

    /**
     * 整书章节终态入账（与管线任务同口径：成功/失败均入账，失败烧掉的 token 不消失）。
     * ledgerRun 本身静默容错且按 run 幂等（清旧行再插），重复调用不重复累计。
     * 按本章有效档位解析用户模型引用入账（提档章以其 qualityMode 为准）；
     * 解析失败只影响台账模型名口径，绝不回滚终态事务，故此处再包一层兜底。
     */
    private void ledgerCost(BookExecutionClaim claim, CreationMode mode) {
        com.linpj.novel.create.module.creation.pipeline.model.ModelRef ref = null;
        if (modelRefs != null) {
            try {
                ref = modelRefs.resolveForBook(claim.bookId(), mode);
            } catch (RuntimeException ignored) {
                ref = null;
            }
        }
        costLedgerService.ledgerRun(claim.taskId(), mode.name(), claim.bookId(), null, ref);
    }

    /** 锁定 */
    private void lock(Work work) {
        var claim = work.claim();
        var binding = work.binding();
        if (storage.lockLease(claim.taskId(), claim.generation(), binding.runId(), binding.chapterKey().toString(),
                binding.attempt(), binding.snapshotId(), binding.fingerprint()) == null) {
            throw new BookLeaseLost();
        }
    }

    /**
     * A2 导演细化章卡：只针对未尝试、未启动的章；插入新版本而非原地修改。
     *
     * @return 新章卡版本号
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public int refineCard(long runId, UUID chapterKey, com.google.gson.JsonObject patch) {
        if (chapterKey == null || patch == null || patch.isEmpty()) {
            throw conflict("章节细化参数无效");
        }
        var item = inputs.lockConfirmedItem(runId, chapterKey);
        if (item == null || item.attempt() != 0 || item.executionTaskId() != null) {
            throw conflict("只能细化尚未尝试的章节");
        }
        var latest = storage.latestCard(runId, chapterKey.toString());
        if (latest == null) {
            storage.insertInitialCard(runId, chapterKey.toString(), item.card());
            latest = new BookChapterExecutionMapper.Card(1, item.card());
        }
        var card = JsonUtil.fromJson(latest.card(), com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard.class);
        if (card == null || !chapterKey.equals(card.chapterKey())) {
            throw conflict("执行章卡缺失或与章节不匹配");
        }
        var refined = merge(card, patch);
        if (blank(refined.title()) || blank(refined.objective()) || blank(refined.plotTurn())
                || refined.targetWords() == null || refined.targetWords() <= 0) {
            throw new com.linpj.novel.create.common.exception.BusinessException(
                    com.linpj.novel.create.common.exception.ErrorCode.PARAMS_ERROR, "细化后的章卡不完整");
        }
        if (storage.insertCardRevision(runId, chapterKey.toString(), latest.revision() + 1,
                JsonUtil.toJson(refined)) != 1) {
            throw conflict("章卡版本已变化");
        }
        return latest.revision() + 1;
    }

    /** 合并 */
    private static com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard merge(
            com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard card, com.google.gson.JsonObject patch) {
        return new com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard(card.chapterKey(),
                patchText(patch, "title", card.title()),
                patchText(patch, "objective", card.objective()),
                patchText(patch, "plotTurn", card.plotTurn()),
                patch.has("targetWords") ? patch.get("targetWords").getAsInt() : card.targetWords(),
                patchText(patch, "storyTime", card.storyTime()));
    }

    /** 修补文本 */
    private static String patchText(com.google.gson.JsonObject patch, String field, String fallback) {
        return patch.has(field) ? patch.get(field).getAsString() : fallback;
    }

    /** 空白 */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** 解析 */
    public static Binding parse(String json) {
        Binding binding;
        try {
            binding = JsonUtil.fromJson(json, Binding.class);
        } catch (RuntimeException e) {
            throw conflict("候选任务的快照绑定无效");
        }
        if (binding == null || !binding.valid()) {
            throw conflict("候选任务的快照绑定无效");
        }
        return binding;
    }

    private void publishStage(Work work, String stage, String status, int round) {
        if (eventPublisher == null || work == null || work.binding() == null) {
            return;
        }
        try {
            var binding = work.binding();
            eventPublisher.publishStage(binding.runId(), binding.chapterKey().toString(),
                    ordinalOf(work), stage, status, round);
        } catch (RuntimeException e) {
            log.warn("发布 run={} stage={} 事件失败，已忽略: {}", work.binding().runId(), stage, e.getMessage());
        }
    }

    private void publishChapterDone(Work work, String status, Long candidateId, int actualWords) {
        if (eventPublisher == null || work == null || work.binding() == null) {
            return;
        }
        try {
            var binding = work.binding();
            eventPublisher.publishChapterDone(binding.runId(), binding.chapterKey().toString(),
                    ordinalOf(work), status, candidateId, actualWords);
        } catch (RuntimeException e) {
            log.warn("发布 run={} chapter_done 事件失败，已忽略: {}", work.binding().runId(), e.getMessage());
        }
    }

    private static int ordinalOf(Work work) {
        return work == null || work.snapshot() == null ? 0 : work.snapshot().ordinal();
    }

}
