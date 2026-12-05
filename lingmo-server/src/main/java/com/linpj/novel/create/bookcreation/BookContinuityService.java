package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookContinuityMapper;
import com.linpj.novel.create.mapper.novel.BookContinuityMapper.Current;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Run;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.List;
import java.util.UUID;

import static com.linpj.novel.create.bookcreation.BookCreationContextService.conflict;
import static com.linpj.novel.create.bookcreation.BookRunAdvancer.requireWrite;

@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookContinuityService {
    static final String WAITING = "CONTINUITY";
    static final CreationTaskKind KIND = CreationTaskKind.BOOK_EXTRACTION;

    private final BookContinuityMapper storage;
    private final BookCreationRunMapper runs;
    private final BookCreationContextService snapshots;
    private final BookCreationExecution executions;
    private final BookRunWakeup wakeup;

    public BookContinuityService(BookContinuityMapper storage, BookCreationRunMapper runs, BookCreationContextService snapshots,
                                 BookCreationExecution executions, BookRunWakeup wakeup) {
        this.storage = storage;
        this.runs = runs;
        this.snapshots = snapshots;
        this.executions = executions;
        this.wakeup = wakeup;
    }

    record Work(BookExecutionClaim claim, Current candidate, BookCreationSnapshot snapshot) {}
    private record Binding(long candidateId, long snapshotId, String fingerprint) {}

    @Transactional(propagation = Propagation.MANDATORY)
    String ensure(Run run, String chapterKey, long candidateId) {
        var candidate = requireCandidate(run, chapterKey, candidateId);
        if (candidate.extractionTaskId() == null) {
            enqueue(run, candidate);
        } else if ("FAILED".equals(candidate.extractionStatus())) {
            return Objects.requireNonNullElse(candidate.extractionError(), "候选连续性提取失败，可重试提取");
        } else if ("COMPLETED".equals(candidate.extractionStatus())) {
            return "候选存在硬约束冲突或无法判定的关键约束，请查看候选报告";
        }
        return null;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    long retry(Run run, UUID chapterKey, long candidateId) {
        if (!"NEEDS_ATTENTION".equals(run.status()) || !WAITING.equals(run.waitingReason())) {
            throw conflict("当前整书任务不在连续性待处理状态");
        }
        var candidate = requireCandidate(run, chapterKey.toString(), candidateId);
        if (!"FAILED".equals(candidate.extractionStatus())) {
            throw conflict("仅提取失败的当前候选稿可以重试提取");
        }
        long taskId = enqueue(run, candidate);
        requireWrite(runs.transition(run.id(), run.version(), "QUEUED", WAITING, null));
        return taskId;
    }

    private Current requireCandidate(Run run, String chapterKey, long candidateId) {
        var candidate = storage.chapter(run.id(), chapterKey);
        if (candidate == null || candidate.id() != candidateId) {
            throw conflict("当前候选已变化，请刷新后重试");
        }
        return candidate;
    }

    private long enqueue(Run run, Current candidate) {
        String key = "book-extraction:" + candidate.id() + ":" + Objects.requireNonNullElse(candidate.extractionTaskId(), 0L);
        var binding = new Binding(candidate.id(), candidate.snapshotId(), candidate.fingerprint());
        long taskId = executions.enqueue(run.planId(), run.id(), KIND, CreationMode.valueOf(run.qualityMode()), key, binding);
        requireWrite(storage.attach(candidate.id(), candidate.extractionTaskId(), taskId));
        return taskId;
    }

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
    }

    @Transactional
    public void fail(BookExecutionClaim claim, String reason, BookModelFailure.Kind kind) {
        if (executions.fail(claim.taskId(), KIND, claim.generation(), reason, kind == null ? null : kind.name())) {
            wakeup.afterChild(claim.runId(), claim.taskId());
        }
    }

    Current current(long runId, String chapterKey) {
        return storage.chapter(runId, chapterKey);
    }

    List<Current> chapters(long runId) {
        return storage.chapters(runId);
    }

    boolean retryable(long runId) {
        return storage.retryable(runId);
    }
}
