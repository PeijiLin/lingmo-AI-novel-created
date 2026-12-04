package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper;
import com.linpj.novel.create.pipeline.CreationPipelineService.CandidateOutcome;
import com.linpj.novel.create.pipeline.CreationPipelineService.CandidateCheckpoint;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import com.linpj.novel.create.pojo.pipeline.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.utils.ChapterText;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

import static com.linpj.novel.create.bookcreation.BookCreationContextService.conflict;

@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookChapterExecutionService {
    static final CreationTaskKind KIND = CreationTaskKind.BOOK_CHAPTER;
    private final BookChapterExecutionMapper storage;
    private final BookCreationContextService inputs;
    private final BookCreationExecution executions;
    private final BookRunWakeup wakeup;

    public BookChapterExecutionService(BookChapterExecutionMapper storage, BookCreationContextService inputs,
                                       BookCreationExecution executions, BookRunWakeup wakeup) {
        this.storage = storage;
        this.inputs = inputs;
        this.executions = executions;
        this.wakeup = wakeup;
    }

    public record Binding(long runId, UUID chapterKey, int attempt, long snapshotId, String fingerprint) {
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
        long taskId = executions.enqueue(item.planId(), runId, KIND, CreationMode.STANDARD,
                "book-chapter:" + runId + ":" + chapterKey + ":" + attempt, binding);
        if (storage.bindAttempt(runId, chapterKey.toString(), item.attempt(), attempt, taskId) != 1) {
            throw conflict("候选尝试已变化");
        }
        return taskId;
    }

    BookExecutionClaim claim(long taskId) {
        return executions.claim(taskId, KIND);
    }

    Work load(BookExecutionClaim claim) {
        var binding = parse(claim.params());
        if (!Objects.equals(claim.runId(), binding.runId())) {
            throw conflict("候选任务与快照所属父任务不匹配");
        }
        var snapshot = inputs.load(binding.snapshotId(), binding.fingerprint(), binding.runId(), binding.chapterKey(),
                claim.bookId(), claim.planId());
        return new Work(claim, binding, snapshot);
    }

    @Transactional
    public void renew(Work work) {
        executions.lockChapterAdmission();
        lock(work);
        if (storage.renew(work.claim().taskId(), work.claim().generation()) != 1) {
            throw new BookLeaseLost();
        }
    }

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
        if (storage.recordStage(claim.taskId(), stage.name(), usage) != 1) {
            throw new BookLeaseLost();
        }
    }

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

    long recordedTokens(Work work) {
        return work.claim().generation() > 1 ? storage.recordedTokens(work.claim().taskId()) : 0L;
    }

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
        var usage = outcome.usage();
        if (storage.recordUsage(claim.taskId(), outcome.degraded(), usage.getElapsedMs()) != 1) {
            throw new BookLeaseLost();
        }
        executions.complete(claim.taskId(), KIND, claim.generation(), result);
        wakeup.afterChild(binding.runId(), claim.taskId());
    }

    @Transactional
    public void reject(Work work, String reason) {
        lock(work);
        if (!rejectInvalid(work.claim(), reason)) {
            throw new BookLeaseLost();
        }
    }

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
            wakeup.afterChild(work.binding().runId(), claim.taskId());
        }
    }

    @Transactional
    public boolean rejectInvalid(BookExecutionClaim claim, String reason) {
        boolean failed = executions.fail(claim.taskId(), KIND, claim.generation(), reason);
        if (failed && claim.runId() != null) {
            wakeup.afterChild(claim.runId(), claim.taskId());
        }
        return failed;
    }

    private void lock(Work work) {
        var claim = work.claim();
        var binding = work.binding();
        if (storage.lockLease(claim.taskId(), claim.generation(), binding.runId(), binding.chapterKey().toString(),
                binding.attempt(), binding.snapshotId(), binding.fingerprint()) == null) {
            throw new BookLeaseLost();
        }
    }

    static Binding parse(String json) {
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

}
