package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookContinuityMapper;
import com.linpj.novel.create.module.creation.mapper.BookContinuityMapper.Current;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.pojo.BookCreationIssueResolveRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationIssueBatchResolveRequest;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.List;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/** 书籍连续性服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookContinuityService {
    private static final Logger log = LoggerFactory.getLogger(BookContinuityService.class);
    /** WAITING */
    public static final String WAITING = "CONTINUITY";
    /** KIND */
    static final CreationTaskKind KIND = CreationTaskKind.BOOK_EXTRACTION;

    /** 书籍连续性数据访问接口 */
    private final BookContinuityMapper storage;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 快照 */
    private final BookCreationContextService snapshots;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时不发布） */
    private BookRunEventPublisher eventPublisher;

    public BookContinuityService(BookContinuityMapper storage, BookCreationRunMapper runs, BookCreationContextService snapshots,
                                 BookCreationExecution executions, BookRunWakeup wakeup) {
        this.storage = storage;
        this.runs = runs;
        this.snapshots = snapshots;
        this.executions = executions;
        this.wakeup = wakeup;
    }

    @Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    record Work(BookExecutionClaim claim, Current candidate, BookCreationSnapshot snapshot) {}
    /** 绑定记录类 */
    private record Binding(long candidateId, long snapshotId, String fingerprint) {}

    /** 确保 */
    @Transactional(propagation = Propagation.MANDATORY)
    public String ensure(Run run, String chapterKey, long candidateId) {
        var candidate = requireCandidate(run, chapterKey, candidateId);
        if (candidate.state() != null && !candidate.state().isBlank()) {
            return null;
        }
        if (candidate.extractionTaskId() == null) {
            enqueue(run, candidate);
        } else if ("FAILED".equals(candidate.extractionStatus())) {
            return Objects.requireNonNullElse(candidate.extractionError(), "候选连续性提取失败，可重试提取");
        } else if ("COMPLETED".equals(candidate.extractionStatus())) {
            return "候选存在硬约束冲突或无法判定的关键约束，请查看候选报告";
        }
        return null;
    }

    /** 重试 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long retry(Run run, UUID chapterKey, long candidateId) {
        if (!"NEEDS_ATTENTION".equals(run.status()) || !WAITING.equals(run.waitingReason())) {
            throw conflict("当前整书任务不在连续性待处理状态");
        }
        var candidate = requireCandidate(run, chapterKey.toString(), candidateId);
        if (!"FAILED".equals(candidate.extractionStatus())) {
            throw conflict("仅提取失败的当前候选稿可以重试提取");
        }
        long taskId = enqueue(run, candidate);
        requireWrite(runs.transition(run.id(), run.version(), "QUEUED", WAITING, null));
        publishRunStatus(run.id(), "QUEUED", WAITING);
        return taskId;
    }

    /**
     * 语义误报裁定：作者核对正文后将指定候选版本的某个非通过判定标记为误报。
     * 全部判定通过（含已裁定）时落库连续性 State 并唤醒父任务；绑定校验保证只对该候选版本生效。
     */
    @Transactional
    public void adjudicate(long bookId, long runId, UUID chapterKey, String issueId, BookCreationIssueResolveRequest request) {
        Objects.requireNonNull(request, "裁定请求不能为空");
        if (issueId == null || issueId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "问题 ID 不能为空");
        }
        requireReason(request.reason());
        var run = lockRun(bookId, runId, request.expectedVersion());
        var applied = apply(run, chapterKey, List.of(
                new Item(issueId, request.candidateId(), request.candidateRevision(), request.reason())));
        if (applied.count() > 0) {
            wake(run, List.of(applied));
        }
    }

    /**
     * 批量裁定：先校验全部条目，再统一写入；任一条目绑定过期时整批不落库。
     *
     * @return 实际生效的裁定数量（已裁定/已通过的条目不重复计数）
     */
    @Transactional
    public int adjudicateBatch(long bookId, long runId, BookCreationIssueBatchResolveRequest request) {
        if (request == null || request.expectedVersion() <= 0 || request.items() == null
                || request.items().isEmpty() || request.items().size() > 50) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "批量裁定请求无效（1-50 项）");
        }
        for (var item : request.items()) {
            if (item == null || item.chapterKey() == null || item.issueId() == null || item.issueId().isBlank()) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "批量裁定项缺少章节或问题 ID");
            }
            requireReason(item.reason());
        }
        var run = lockRun(bookId, runId, request.expectedVersion());
        var grouped = new java.util.LinkedHashMap<UUID, List<Item>>();
        for (var item : request.items()) {
            grouped.computeIfAbsent(item.chapterKey(), key -> new java.util.ArrayList<>())
                    .add(new Item(item.issueId(), item.candidateId(), item.candidateRevision(), item.reason()));
        }
        var prepared = new java.util.ArrayList<Prepared>();
        for (var entry : grouped.entrySet()) {
            prepared.add(prepare(run, entry.getKey(), entry.getValue()));
        }
        int applied = 0;
        var passed = new java.util.ArrayList<Applied>();
        for (var p : prepared) {
            var result = write(p);
            applied += result.count();
            if (result.passed()) {
                passed.add(result);
            }
        }
        if (!passed.isEmpty()) {
            wake(run, passed);
        }
        return applied;
    }

    /** 项目记录类 */
    private record Item(String issueId, long candidateId, int candidateRevision, String reason) {}

    /** Prepared记录类 */
    private record Prepared(Current candidate, BookContinuity.Report updated, int count) {}

    /** Applied记录类 */
    private record Applied(long candidateId, Long extractionTaskId, boolean passed, int count) {}

    /** 锁定运行 */
    private Run lockRun(long bookId, long runId, long expectedVersion) {
        var run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw conflict("整书任务不存在");
        }
        if (run.version() != expectedVersion) {
            throw conflict("任务版本已变化，请刷新后重试");
        }
        return run;
    }

    /** 确保原因 */
    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "裁定理由不能为空且不超过 500 字");
        }
    }

    /** prepare */
    private Prepared prepare(Run run, UUID chapterKey, List<Item> items) {
        var candidate = storage.chapter(run.id(), chapterKey.toString());
        if (candidate == null) {
            throw conflict("候选不存在");
        }
        if (candidate.report() == null) {
            throw conflict("该候选尚无连续性报告");
        }
        var report = JsonUtil.fromJson(candidate.report(), BookContinuity.Report.class);
        if (report == null || report.checks() == null) {
            throw conflict("该候选尚无连续性报告");
        }
        var checks = new java.util.ArrayList<>(report.checks());
        int count = 0;
        for (var item : items) {
            if (candidate.id() != item.candidateId() || candidate.revision() != item.candidateRevision()) {
                throw conflict("候选版本已变化，请刷新后重试");
            }
            var target = checks.stream().filter(c -> item.issueId().equals(c.checkId())).findFirst().orElse(null);
            if (target == null) {
                throw conflict("问题不存在于该候选报告");
            }
            if (target.verdict() == BookContinuity.Verdict.PASS) {
                throw conflict("该问题已通过，无需裁定");
            }
            if (target.adjudicated()) {
                continue;
            }
            String reason = item.reason().strip();
            for (int i = 0; i < checks.size(); i++) {
                if (item.issueId().equals(checks.get(i).checkId())) {
                    checks.set(i, checks.get(i).adjudicate(reason));
                }
            }
            count++;
        }
        var updated = new BookContinuity.Report(report.storyTime(), report.summary(), report.facts(),
                List.copyOf(checks), report.warnings());
        return new Prepared(candidate, updated, count);
    }

    /** 应用 */
    private Applied apply(Run run, UUID chapterKey, List<Item> items) {
        return write(prepare(run, chapterKey, items));
    }

    /** 写入 */
    private Applied write(Prepared prepared) {
        var candidate = prepared.candidate();
        if (prepared.count() == 0) {
            return new Applied(candidate.id(), candidate.extractionTaskId(), prepared.updated().passed(), 0);
        }
        requireWrite(storage.updateReport(candidate.id(), JsonUtil.toJson(prepared.updated())));
        if (prepared.updated().passed()) {
            requireWrite(storage.updateState(candidate.id(), JsonUtil.toJson(prepared.updated().state())));
            runs.bumpBlackboard(candidate.runId());
            publishStage(candidate.runId(), candidate.chapterKey(), "COMPLETED", candidate.revision());
            clearChapterBuffer(candidate.runId(), candidate.chapterKey());
        } else {
            int remaining = countPending(prepared.updated());
            publishConflict(candidate.runId(), candidate.chapterKey(),
                    conflictSummary(prepared.updated(), remaining), remaining);
        }
        return new Applied(candidate.id(), candidate.extractionTaskId(), prepared.updated().passed(), prepared.count());
    }

    /** wake */
    private void wake(Run run, List<Applied> passed) {
        if ("NEEDS_ATTENTION".equals(run.status()) && WAITING.equals(run.waitingReason())) {
            requireWrite(runs.transition(run.id(), run.version(), "QUEUED", null, null));
            wakeup.afterTransition(run.id(), run.version() + 1);
            publishRunStatus(run.id(), "QUEUED", null);
            return;
        }
        for (var applied : passed) {
            wakeup.afterContinuity(run.id(), applied.candidateId(),
                    applied.extractionTaskId() == null ? 0L : applied.extractionTaskId());
        }
    }

    /** 确保候选 */
    private Current requireCandidate(Run run, String chapterKey, long candidateId) {
        var candidate = storage.chapter(run.id(), chapterKey);
        if (candidate == null || candidate.id() != candidateId) {
            throw conflict("当前候选已变化，请刷新后重试");
        }
        return candidate;
    }

    /** 入队 */
    private long enqueue(Run run, Current candidate) {
        String key = "book-extraction:" + candidate.id() + ":" + Objects.requireNonNullElse(candidate.extractionTaskId(), 0L);
        var binding = new Binding(candidate.id(), candidate.snapshotId(), candidate.fingerprint());
        long taskId = executions.enqueue(run.planId(), run.id(), KIND, CreationMode.valueOf(run.qualityMode()), key, binding);
        requireWrite(storage.attach(candidate.id(), candidate.extractionTaskId(), taskId));
        publishStage(run.id(), candidate.chapterKey(), "STARTED", candidate.revision());
        return taskId;
    }

    /** 加载 */
    Work load(BookExecutionClaim claim) {
        var candidate = storage.execution(claim.taskId());
        Binding binding;
        try {
            binding = JsonUtil.fromJson(claim.params(), Binding.class);
        } catch (RuntimeException e) {
            throw conflict("连续性任务绑定无效");
        }
        if (candidate == null || binding == null || !Objects.equals(claim.runId(), candidate.runId())
                || claim.bookId() != candidate.bookId() || claim.planId() != candidate.planId()
                || binding.candidateId() != candidate.id() || binding.snapshotId() != candidate.snapshotId()
                || !Objects.equals(binding.fingerprint(), candidate.fingerprint())) {
            throw conflict("连续性任务与当前候选或快照不匹配");
        }
        var snapshot = snapshots.load(candidate.snapshotId(), candidate.fingerprint(), candidate.runId(),
                UUID.fromString(candidate.chapterKey()), candidate.bookId(), candidate.planId());
        return new Work(claim, candidate, snapshot);
    }

    /** 完成 */
    @Transactional
    public void finish(Work work, BookContinuity.Report report) {
        var claim = work.claim();
        runs.lock(work.candidate().runId());
        var current = storage.execution(claim.taskId());
        if (current == null || current.id() != work.candidate().id()
                || current.snapshotId() != work.candidate().snapshotId()
                || storage.save(current.id(), claim.taskId(), claim.generation(),
                report.passed() ? JsonUtil.toJson(report.state()) : null, JsonUtil.toJson(report)) != 1) {
            throw new BookLeaseLost();
        }
        // A3.2：连续性状态结算是黑板有效变化（含通过/阻断两种结果）
        runs.bumpBlackboard(current.runId());
        executions.complete(claim.taskId(), KIND, claim.generation(), report);
        wakeup.afterContinuity(current.runId(), current.id(), claim.taskId());
        if (eventPublisher != null) {
            int ordinal = ordinalOf(current.runId(), current.chapterKey());
            if (report.passed()) {
                publishStageWithOrdinal(current.runId(), current.chapterKey(), ordinal, "COMPLETED", current.revision());
            } else {
                int issueCount = countPending(report);
                publishStageWithOrdinal(current.runId(), current.chapterKey(), ordinal, "CONFLICT", current.revision());
                publishConflictWithOrdinal(current.runId(), current.chapterKey(), ordinal,
                        conflictSummary(report, issueCount), issueCount);
            }
            clearChapterBuffer(current.runId(), current.chapterKey());
        }
    }

    /** 失败 */
    @Transactional
    public void fail(BookExecutionClaim claim, String reason, BookModelFailure.Kind kind) {
        if (executions.fail(claim.taskId(), KIND, claim.generation(), reason, kind == null ? null : kind.name())) {
            wakeup.afterChild(claim.runId(), claim.taskId());
            if (eventPublisher != null && claim.runId() != null) {
                try {
                    Current current = storage.execution(claim.taskId());
                    if (current != null && current.chapterKey() != null) {
                        int ordinal = ordinalOf(current.runId(), current.chapterKey());
                        publishStageWithOrdinal(current.runId(), current.chapterKey(), ordinal, "FAILED", current.revision());
                        clearChapterBuffer(current.runId(), current.chapterKey());
                    }
                } catch (RuntimeException e) {
                    log.warn("发布 run={} task={} CONTINUITY 失败事件失败，已忽略: {}",
                            claim.runId(), claim.taskId(), e.getMessage());
                }
            }
        }
    }

    /** 当前 */
    public Current current(long runId, String chapterKey) {
        return storage.chapter(runId, chapterKey);
    }

    /** 章节 */
    public List<Current> chapters(long runId) {
        return storage.chapters(runId);
    }

    /** 可重试的 */
    public boolean retryable(long runId) {
        return storage.retryable(runId);
    }

    private void publishStage(long runId, String chapterKey, String status, int round) {
        if (eventPublisher == null) {
            return;
        }
        publishStageWithOrdinal(runId, chapterKey, ordinalOf(runId, chapterKey), status, round);
    }

    private void publishStageWithOrdinal(long runId, String chapterKey, int ordinal, String status, int round) {
        try {
            eventPublisher.publishStage(runId, chapterKey, ordinal, WAITING, status, round);
        } catch (RuntimeException e) {
            log.warn("发布 run={} chapter={} CONTINUITY 阶段事件失败，已忽略: {}", runId, chapterKey, e.getMessage());
        }
    }

    private void publishConflict(long runId, String chapterKey, String summary, int issueCount) {
        if (eventPublisher == null) {
            return;
        }
        publishConflictWithOrdinal(runId, chapterKey, ordinalOf(runId, chapterKey), summary, issueCount);
    }

    private void publishConflictWithOrdinal(long runId, String chapterKey, int ordinal, String summary, int issueCount) {
        try {
            eventPublisher.publishConflict(runId, chapterKey, ordinal, summary, issueCount);
        } catch (RuntimeException e) {
            log.warn("发布 run={} chapter={} 连续性冲突事件失败，已忽略: {}", runId, chapterKey, e.getMessage());
        }
    }

    private void publishRunStatus(long runId, String status, String waitingReason) {
        if (eventPublisher == null) {
            return;
        }
        try {
            eventPublisher.publishRunStatus(runId, status, waitingReason);
        } catch (RuntimeException e) {
            log.warn("发布 run={} 状态事件失败，已忽略: {}", runId, e.getMessage());
        }
    }

    private void clearChapterBuffer(long runId, String chapterKey) {
        if (eventPublisher == null || chapterKey == null) {
            return;
        }
        try {
            eventPublisher.clearChapterBuffer(runId, chapterKey);
        } catch (RuntimeException e) {
            log.warn("清理 run={} chapter={} 在途缓冲失败，已忽略: {}", runId, chapterKey, e.getMessage());
        }
    }

    /** 仅在 eventPublisher 存在时查询章序，避免旧单测产生额外 mapper 交互。 */
    private int ordinalOf(long runId, String chapterKey) {
        if (chapterKey == null) {
            return 0;
        }
        try {
            var list = runs.chapters(runId);
            if (list == null) {
                return 0;
            }
            return list.stream()
                    .filter(ch -> ch != null && chapterKey.equals(ch.chapterKey()))
                    .mapToInt(BookCreationRunMapper.Chapter::ordinal)
                    .findFirst()
                    .orElse(0);
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static int countPending(BookContinuity.Report report) {
        if (report == null || report.checks() == null) {
            return 0;
        }
        int count = 0;
        for (var check : report.checks()) {
            if (check != null && check.verdict() != BookContinuity.Verdict.PASS && !check.adjudicated()) {
                count++;
            }
        }
        return count;
    }

    private static String conflictSummary(BookContinuity.Report report, int issueCount) {
        if (report != null && report.summary() != null && !report.summary().isBlank()) {
            return report.summary();
        }
        if (report != null && report.checks() != null) {
            for (var check : report.checks()) {
                if (check != null && check.verdict() != BookContinuity.Verdict.PASS && !check.adjudicated()
                        && check.description() != null && !check.description().isBlank()) {
                    return check.description();
                }
            }
        }
        return "发现 " + issueCount + " 条连续性问题";
    }
}
