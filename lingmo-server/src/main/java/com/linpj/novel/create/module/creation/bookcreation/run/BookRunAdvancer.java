package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorTaskParams;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.user.service.NotificationService;
import com.linpj.novel.create.common.utils.ChapterText;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.extern.slf4j.Slf4j;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorContextService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorProgressService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.ChapterSettlementRebuildGate;

/** 书籍运行推进器 */
@Slf4j
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunAdvancer {

    /** T7 站内通知（setter 注入，存量单测构造不受影响；未注入则跳过通知） */
    private NotificationService notificationService;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时不发布） */
    private BookRunEventPublisher eventPublisher;

    @Autowired
    public void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** Workflow策略 */
    private final WorkflowStrategy workflow;
    /** 校验器 */
    private final BookCreationActionValidator validator;
    /** 执行器 */
    private final BookCreationActionExecutor executor;
    /** 策略 */
    private final BookCreationPolicyResolver policies;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 输入 */
    private final BookCreationContextService inputs;
    /** 连续性 */
    private final BookContinuityService continuity;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 导演上下文 */
    private final BookDirectorContextService directorContexts;
    /** 导演配置属性 */
    private final BookDirectorProperties directorProperties;
    /** 导演进度 */
    private final BookDirectorProgressService directorProgress;
    /** 结算 */
    private final BookSettlementMapper settlements;
    /** 评审 */
    private final BookVolumeReviewService reviews;

    public BookRunAdvancer(BookCreationRunMapper runs, WorkflowStrategy workflow, BookCreationActionValidator validator,
                           BookCreationActionExecutor executor, BookCreationPolicyResolver policies, BookRunWakeup wakeup,
                           BookCreationContextService inputs, BookContinuityService continuity,
                           BookCreationExecution executions, BookDirectorContextService directorContexts,
                           BookDirectorProperties directorProperties, BookDirectorProgressService directorProgress,
                           BookSettlementMapper settlements, BookVolumeReviewService reviews) {
        this.runs = runs;
        this.workflow = workflow;
        this.validator = validator;
        this.executor = executor;
        this.policies = policies;
        this.wakeup = wakeup;
        this.inputs = inputs;
        this.continuity = continuity;
        this.executions = executions;
        this.directorContexts = directorContexts;
        this.directorProperties = directorProperties;
        this.directorProgress = directorProgress;
        this.settlements = settlements;
        this.reviews = reviews;
    }

    /** One transition per delivery. New work is published only after the dispatch transaction commits. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void advance(BookRunWakeup.Event event) {
        Run run = runs.lock(event.runId());
        if (run == null || (event.version() != null && run.version() != event.version())) {
            return;
        }
        switch (run.status()) {
            case "QUEUED" -> advanceQueued(run);
            case "RUNNING", "PAUSING" -> settleChild(run);
            case "CANCELLED" -> settleCancelledChild(run);
            default -> { }
        }
    }

    /** 推进Queued */
    private void advanceQueued(Run run) {
        // L2 跨卷接续：已采用正文前缀未完成正式结算时等待，不提前读取未定型的正式状态。
        if (!settled(run)) {
            if (!"SETTLEMENT".equals(run.waitingReason())) {
                transition(run, "QUEUED", "SETTLEMENT", "等待前文章节正式结算");
            }
            return;
        }
        if ("SETTLEMENT".equals(run.waitingReason())) {
            transition(run, "QUEUED", null, null);
            wakeup.afterTransition(run.id(), run.version() + 1);
            return;
        }
        List<Chapter> chapters = runs.chapters(run.id());
        if (!matchesRange(run, chapters)) {
            transition(run, "NEEDS_ATTENTION", null, "任务章序与确认范围不一致");
            return;
        }
        int nextIndex = 0;
        while (nextIndex < chapters.size() && ready(chapters.get(nextIndex))) {
            var candidate = chapters.get(nextIndex);
            if (!candidate.continuityReady()) {
                awaitContinuity(run, candidate);
                return;
            }
            if (nextIndex == 0 && run.trialEnabled() && !run.trialConfirmed()) {
                transition(run, "WAITING_CONFIRMATION", "TRIAL", null);
                return;
            }
            nextIndex++;
        }
        Chapter next = nextIndex < chapters.size() ? chapters.get(nextIndex) : null;
        if (next != null && (!List.of("PENDING", "STALE").contains(next.status())
                || (run.trialEnabled() && !run.trialConfirmed() && nextIndex != 0))) {
            transition(run, "NEEDS_ATTENTION", null, "待写章节的当前状态无法继续派发");
            return;
        }
        try {
            if (next == null) {
                verifyCompletedRange(run, chapters);
            }
            execute(run, next);
        } catch (BusinessException e) {
            // M4 may already have written to this transaction. Roll it back before recording the block.
            throw new Blocked(run.id(), run.version(), e.getMessage());
        }
    }

    /** await连续性 */
    private void awaitContinuity(Run run, Chapter candidate) {
        String failure;
        try {
            failure = continuity.ensure(run, candidate.chapterKey(), candidate.candidateId());
        } catch (BusinessException e) {
            throw new Blocked(run.id(), run.version(), e.getMessage());
        }
        if (failure != null) {
            transition(run, "NEEDS_ATTENTION", BookContinuityService.WAITING, failure);
        } else if (!BookContinuityService.WAITING.equals(run.waitingReason())) {
            transition(run, "QUEUED", BookContinuityService.WAITING, null);
        }
    }

    /** 校验已完成范围 */
    private void verifyCompletedRange(Run run, List<Chapter> chapters) {
        for (var chapter : chapters) {
            var item = inputs.lockConfirmedItem(run.id(), UUID.fromString(chapter.chapterKey()));
            if (item == null || chapter.snapshotId() == null || inputs.freeze(item).id() != chapter.snapshotId()) {
                throw conflict("第 " + chapter.ordinal() + " 章的候选输入已变化，请复核后继续");
            }
        }
    }

    /** 执行 */
    private void execute(Run run, Chapter chapter) {
        var policy = policies.readStored(BookExecutionMode.valueOf(run.executionMode()),
                CreationMode.valueOf(run.qualityMode()), BookCreationRunService.permissions(run.permissions()));
        policies.requireModeAvailable(policy.executionMode());
        if (policy.executionMode() == BookExecutionMode.AUTONOMOUS) {
            startDirectorRound(run, chapter);
            return;
        }
        var slot = chapter == null ? null : new ChapterSlot(UUID.fromString(chapter.chapterKey()), chapter.ordinal(),
                Math.incrementExact(chapter.attempt()));
        Phase phase = chapter == null ? Phase.RANGE_COMPLETE
                : run.trialEnabled() && !run.trialConfirmed() ? Phase.FIRST_TRIAL : Phase.NEXT_CHAPTER;
        String identity = "book-run:" + run.id() + ":" + run.version();
        var context = new BookCreationDecisionContext(run.bookId(), run.id(), null, DecisionRole.WORKFLOW, policy,
                run.planVersion(), null, run.version(), BookCreationSnapshot.fingerprint(JsonUtil.toJson(identity)),
                new OrdinalRange(run.startOrdinal(), run.endOrdinal()), slot,
                new Progress(phase, slot == null, slot == null, false), null, null, null);
        var action = validator.validate(context, workflow.next(context),
                UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)));
        var receipt = executor.execute(action);
        if (receipt.status() == ActionReceipt.Status.DISPATCHED) {
            requireWrite(runs.markRunning(run.id(), chapter.chapterKey(), receipt.executionTaskId()));
            transition(run, "RUNNING", "WAITING_CHILD", null);
        } else {
            transition(run, "READY", null, null);
        }
    }

    /**
     * 自主模式只分配导演回合，不同步调用模型：决策由 BOOK_DIRECTOR 执行任务在事务外产出，
     * 提交事务再复核黑板版本并执行动作。
     */
    private void startDirectorRound(Run run, Chapter next) {
        String violation = directorProgress.violation(run.id());
        if (violation != null) {
            transition(run, "NEEDS_ATTENTION", null, violation);
            return;
        }
        String target = next == null ? null : next.chapterKey();
        if (!directorContexts.roundAllowed(run.id(), target, directorProperties.getMaxRoundsPerChapter(),
                directorProperties.getMaxRoundsPerRun())) {
            transition(run, "NEEDS_ATTENTION", null, "导演回合已用尽，请核对后继续");
            return;
        }
        int round = directorContexts.nextRound(run.id());
        executions.enqueue(run.planId(), run.id(), CreationTaskKind.BOOK_DIRECTOR, CreationMode.STANDARD,
                "book-director:" + run.id() + ":" + round,
                new BookDirectorTaskParams(round, run.blackboardRevision()));
        transition(run, "RUNNING", "DECIDING", null);
    }

    /** 结算子项 */
    private void settleChild(Run run) {
        if ("DECIDING".equals(run.waitingReason())) {
            if (runs.hasLiveDirectorTask(run.id())) {
                return;
            }
            if ("PAUSING".equals(run.status())) {
                transition(run, "PAUSED", null, null);
                return;
            }
            if ("RUNNING".equals(run.status())) {
                // 回合任务已终止而状态未落（进程中断窗口）：可重开则回 QUEUED，否则停车人工核对。
                var latest = directorContexts.latestDecision(run.id());
                if (latest == null || "OBSOLETE".equals(latest.status())) {
                    transition(run, "QUEUED", null, null);
                    wakeup.afterTransition(run.id(), run.version() + 1);
                } else {
                    transition(run, "NEEDS_ATTENTION", null, "导演回合状态异常，请核对后继续");
                }
            }
            return;
        }
        // L5：等待导演发起的卷末审查时，先等审查终结（DONE/FAILED 均唤醒续回合），不按章节子任务结算。
        List<Chapter> chapters = null;
        if ("WAITING_CHILD".equals(run.waitingReason())) {
            if (reviews.hasLiveReview(run.id())) {
                return;
            }
            chapters = runs.chapters(run.id());
            boolean chapterRunning = chapters.stream().anyMatch(chapter -> "RUNNING".equals(chapter.status()));
            if (!chapterRunning && reviews.directorReviewSettled(run.id())) {
                if ("PAUSING".equals(run.status())) {
                    transition(run, "PAUSED", null, null);
                } else {
                    transition(run, "QUEUED", null, null);
                    wakeup.afterTransition(run.id(), run.version() + 1);
                }
                return;
            }
        }
        var active = (chapters != null ? chapters : runs.chapters(run.id())).stream()
                .filter(chapter -> "RUNNING".equals(chapter.status())).toList();
        if (active.size() != 1 || active.get(0).taskId() == null || active.get(0).taskStatus() == null) {
            transition(run, "NEEDS_ATTENTION", null, "缺少当前章节执行记录");
            return;
        }
        Chapter chapter = active.get(0);
        if (List.of("PENDING", "RUNNING").contains(chapter.taskStatus())) {
            return;
        }
        if (!retainCandidate(run, chapter)) {
            requireWrite(runs.markChapterBlocked(run.id(), chapter.chapterKey(), chapter.taskId()));
            transition(run, "NEEDS_ATTENTION", null, Objects.requireNonNullElse(chapter.taskError(), "当前章节没有有效候选稿"));
        } else if ("PAUSING".equals(run.status())) {
            transition(run, "PAUSED", null, null);
        } else {
            transition(run, "QUEUED", null, null);
            wakeup.afterTransition(run.id(), run.version() + 1);
        }
    }

    /** retain候选 */
    boolean retainCandidate(Run run, Chapter chapter) {
        if (!"COMPLETED".equals(chapter.taskStatus()) || chapter.taskId() == null || chapter.candidateId() == null
                || ChapterText.isEmpty(chapter.content())) {
            return false;
        }
        requireWrite(runs.selectCandidate(run.id(), chapter.chapterKey(), chapter.taskId(), chapter.candidateId()));
        // A3.2：候选替换（RUNNING→READY 并选定候选）是黑板有效变化，同 Actor 内递增
        runs.selectCandidateBump(run.id(), chapter.chapterKey(), chapter.taskId(), chapter.candidateId());
        return true;
    }

    /** 结算已取消子项 */
    private void settleCancelledChild(Run run) {
        boolean changed = false;
        for (var chapter : runs.chapters(run.id())) {
            if (!"RUNNING".equals(chapter.status()) || "RUNNING".equals(chapter.taskStatus())
                    || "PENDING".equals(chapter.taskStatus())) {
                continue;
            }
            if (!retainCandidate(run, chapter)) {
                requireWrite(runs.cancelSettledChapter(run.id(), chapter.chapterKey()));
            }
            changed = true;
        }
        if (changed) {
            transition(run, "CANCELLED", null, run.closeReason());
        }
    }

    /** 记录Block */
    @Transactional
    public void recordBlock(Blocked blocked) {
        Run run = runs.lock(blocked.runId);
        if (run != null && "QUEUED".equals(run.status()) && run.version() == blocked.version) {
            transition(run, "NEEDS_ATTENTION", null, blocked.getMessage());
        }
    }

    /**
     * 已采用正文前缀是否已完成正式结算（未启用整书结算的书保持旧行为）。
     *
     * <p>水位是单调下界：只要求覆盖前缀内已被结算账本跟踪的章序（手工/单章正文没有结算记录，
     * 不阻塞接续）；投影落后由读取侧的版本核验处理。
     * L2 重建门禁：前缀内仍有未清除的重建标记（改稿后投影未重投完成）时等待，
     * 由 {@code ChapterSettlementRebuildGate} 在三阶段全部 DONE 后清除并唤醒；
     * 标记章位于前缀之后时不影响本基线的读取，直接放行。
     */
    private boolean settled(Run run) {
        var baseline = JsonUtil.fromJson(run.baseline(), BookContinuationBaseline.class);
        int prefix = baseline == null || baseline.prefix() == null ? 0 : baseline.prefix().size();
        if (prefix == 0) {
            return true;
        }
        var state = settlements.state(run.bookId());
        if (state == null) {
            return true;
        }
        // 章节创作台/手工编辑直接写入的章节没有结算账本记录，不能要求水位追平这些章序；
        // 只要求追平前缀内已被 chapter_settlement 跟踪的最大章序，且不存在未完成核心结算的采用版本。
        Integer tracked = settlements.maxSettlementOrdinal(run.bookId(), prefix);
        if (tracked != null && state.settledThroughOrdinal() < tracked) {
            return false;
        }
        if (settlements.hasUnsettledPrefix(run.bookId(), prefix)) {
            return false;
        }
        return state.rebuildFromOrdinal() == null || state.rebuildFromOrdinal() > prefix;
    }

    /** ready */
    private static boolean ready(Chapter chapter) {
        return List.of("READY", "ADOPTED").contains(chapter.status()) && chapter.candidateId() != null
                && !ChapterText.isEmpty(chapter.content());
    }

    /** 匹配范围 */
    private static boolean matchesRange(Run run, List<Chapter> chapters) {
        if (chapters.size() != (long) run.endOrdinal() - run.startOrdinal() + 1) {
            return false;
        }
        for (int index = 0; index < chapters.size(); index++) {
            if (chapters.get(index).ordinal() != run.startOrdinal() + index) {
                return false;
            }
        }
        return true;
    }

    /** 流转 */
    private void transition(Run run, String status, String reason, String detail) {
        requireWrite(runs.transition(run.id(), run.version(), status, reason, detail));
        notifyStateChanged(run, status, detail);
        publishStateChanged(run, status, reason, detail);
    }

    /** 发布推进器触发的 run 状态与试写待办事件（异常隔离，不阻断主事务）。 */
    private void publishStateChanged(Run run, String status, String reason, String detail) {
        if (eventPublisher == null) {
            return;
        }
        try {
            eventPublisher.publishRunStatus(run.id(), status, reason);
            if ("WAITING_CONFIRMATION".equals(status) && "TRIAL".equals(reason)) {
                String summary = detail != null && !detail.isBlank()
                        ? detail : "试写章节已就绪，请确认是否继续";
                eventPublisher.publishTodo(run.id(), "TRIAL", "trial:" + run.id(), summary);
            }
        } catch (RuntimeException e) {
            log.warn("发布 run={} status={} reason={} SSE 事件失败，已忽略: {}",
                    run.id(), status, reason, e.getMessage());
        }
    }

    /** T7：进入待处理/等待确认是作者必须行动的状态，落站内通知（失败不阻断推进）。 */
    private void notifyStateChanged(Run run, String status, String detail) {
        if (notificationService == null || status.equals(run.status())) return;
        try {
            if ("NEEDS_ATTENTION".equals(status)) {
                notificationService.notifyBookAuthor(run.bookId(), "RUN_ATTENTION", "整书任务需要处理",
                        detail != null && !detail.isBlank() ? detail : "任务已停在待处理状态，请到整书创作台核对。",
                        "/creation/" + run.bookId());
            } else if ("WAITING_CONFIRMATION".equals(status)) {
                notificationService.notifyBookAuthor(run.bookId(), "RUN_WAITING", "整书任务等待你的确认",
                        detail != null && !detail.isBlank() ? detail : "试写章节或导演问题已就绪，请到整书创作台处理。",
                        "/creation/" + run.bookId());
            }
        } catch (RuntimeException e) {
            log.warn("整书状态通知写入失败（不阻断推进）: runId={}, status={}, error={}",
                    run.id(), status, e.getMessage());
        }
    }

    /** 确保写入 */
    public static void requireWrite(int count) {
        if (count != 1) {
            throw conflict("整书任务状态已变化");
        }
    }

    /** Blocked类 */
    public static final class Blocked extends RuntimeException {
        /** 运行ID */
        private final long runId;
        /** 版本 */
        private final long version;

        Blocked(long runId, long version, String reason) {
            super(reason);
            this.runId = runId;
            this.version = version;
        }
    }
}
