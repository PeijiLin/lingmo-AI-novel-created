package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.AuthorReply;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ExecutionIdentity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationPolicyResolver;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;

/**
 * A2 导演回合的上下文装配：服务端事实（run 投影、黑板版本、策略、预算）→ 决策上下文与输入指纹。
 *
 * <p>指纹只覆盖业务依据（不含执行任务 ID/代次/精确剩余预算）：租约重试不使同一依据过期，
 * 黑板、章节状态、模式或上一拍决策变化则必然过期。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorContextService {
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 策略 */
    private final BookCreationPolicyResolver policies;
    /** 调用 */
    private final BookModelCallMapper calls;
    /** 预算 */
    private final PipelineBudgetProperties budget;
    /** 决策 */
    private final BookDirectorDecisionMapper decisions;
    /** 评审 */
    private final BookVolumeReviewService reviews;

    public BookDirectorContextService(BookCreationRunMapper runs, BookCreationPolicyResolver policies,
                                      BookModelCallMapper calls, PipelineBudgetProperties budget,
                                      BookDirectorDecisionMapper decisions, BookVolumeReviewService reviews) {
        this.runs = runs;
        this.policies = policies;
        this.calls = calls;
        this.budget = budget;
        this.decisions = decisions;
        this.reviews = reviews;
    }

    /** 章节输入记录类 */
    public record ChapterInput(int ordinal, String status, int attempt, Long candidateId, boolean continuityReady) {}

    /** 最后一项决策记录类 */
    public record LastDecision(long id, int round, String action, String status) {}

    /** 作者请求记录类 */
    public record AuthorRequest(String requestId, String type, String optionId, String textHash) {}

    /** 输入指纹的业务依据；字段顺序变化由规范化 JSON 吸收。 */
    public record DirectorInputs(long bookId, long runId, long planId, long planVersion, long blackboardRevision,
                                 String runStatus, String waitingReason, boolean trialEnabled, boolean trialConfirmed,
                                 int startOrdinal, int endOrdinal, String executionMode, String qualityMode,
                                 List<ChapterInput> chapters, LastDecision lastDecision, AuthorRequest authorRequest) {}

    /** 组装 */
    public BookCreationDecisionContext assemble(Run run, BookExecutionClaim claim, AuthorReply reply) {
        BookRunPolicy policy = policies.readStored(BookExecutionMode.valueOf(run.executionMode()),
                CreationMode.valueOf(run.qualityMode()), BookCreationRunService.permissions(run.permissions()));
        List<Chapter> chapters = runs.chapters(run.id());
        Chapter next = nextChapter(chapters);
        ChapterSlot slot = next == null ? null : new ChapterSlot(UUID.fromString(next.chapterKey()), next.ordinal(),
                Math.incrementExact(next.attempt()));
        boolean allCandidates = chapters.stream().allMatch(BookDirectorContextService::ready);
        boolean allContinuity = chapters.stream()
                .filter(chapter -> chapter.candidateId() != null && !"ADOPTED".equals(chapter.status()))
                .allMatch(Chapter::continuityReady);
        boolean hardProblems = chapters.stream().anyMatch(chapter -> "NEEDS_ATTENTION".equals(chapter.status()));
        Phase phase = phase(run, chapters, next, hardProblems);
        var progress = new Progress(phase, allCandidates, allContinuity, hardProblems);
        var identity = new ExecutionIdentity(claim.taskId(), run.id(), CreationTaskKind.BOOK_DIRECTOR,
                claim.generation());
        Row last = decisions.findLatest(run.id());
        String fingerprint = fingerprint(run, chapters, policy, last, reply);
        return new BookCreationDecisionContext(run.bookId(), run.id(), identity, DecisionRole.DIRECTOR, policy,
                run.planVersion(), null, run.blackboardRevision(), fingerprint,
                new OrdinalRange(run.startOrdinal(), run.endOrdinal()), slot, progress, remainingTokens(run.bookId()),
                receipt(last, run.id()), reply, reviews.latestDigest(run.id()));
    }

    /** 指纹 */
    public String fingerprint(Run run, List<Chapter> chapters, BookRunPolicy policy, Row last, AuthorReply reply) {
        var inputs = new DirectorInputs(run.bookId(), run.id(), run.planId(), run.planVersion(),
                run.blackboardRevision(), run.status(), run.waitingReason(), run.trialEnabled(), run.trialConfirmed(),
                run.startOrdinal(), run.endOrdinal(), policy.executionMode().name(), policy.mode().name(),
                chapters.stream().map(chapter -> new ChapterInput(chapter.ordinal(), chapter.status(), chapter.attempt(),
                        chapter.candidateId(), chapter.continuityReady())).toList(),
                last == null ? null : new LastDecision(last.id(), last.roundNo(), last.action(), last.status()),
                reply == null ? null : new AuthorRequest(reply.requestId().toString(), reply.type().name(),
                        reply.optionId(), textHash(reply.text())));
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(inputs));
    }

    /** 作者补充文字的稳定摘要：不同选项/文本必须改变输入指纹。 */
    private static String textHash(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 下一项轮次 */
    public int nextRound(long runId) {
        return Math.addExact(decisions.maxRound(runId), 1);
    }

    /** 最新决策 */
    public Row latestDecision(long runId) {
        return decisions.findLatest(runId);
    }

    /** 回合上限：每目标章与每任务双重硬上限（A5 再补跨恢复预算与无进展熔断）。 */
    public boolean roundAllowed(long runId, String targetChapterKey, int maxPerChapter, int maxPerRun) {
        if (nextRound(runId) > maxPerRun) {
            return false;
        }
        return targetChapterKey == null || decisions.countRoundsForTarget(runId, targetChapterKey) < maxPerChapter;
    }

    /** 下一项章节 */
    public Chapter nextChapter(List<Chapter> chapters) {
        return chapters.stream().filter(chapter -> !ready(chapter)).findFirst().orElse(null);
    }

    /** ready */
    static boolean ready(Chapter chapter) {
        return List.of("READY", "ADOPTED").contains(chapter.status()) && chapter.candidateId() != null
                && !ChapterText.isEmpty(chapter.content());
    }

    /** 阶段 */
    private static Phase phase(Run run, List<Chapter> chapters, Chapter next, boolean hardProblems) {
        if (hardProblems) {
            return Phase.BLOCKED;
        }
        if (run.trialEnabled() && !run.trialConfirmed()) {
            return next != null && next.ordinal() == run.startOrdinal()
                    ? Phase.FIRST_TRIAL : Phase.WAITING_TRIAL_CONFIRMATION;
        }
        if (next == null) {
            return Phase.RANGE_COMPLETE;
        }
        boolean predecessorPending = chapters.stream()
                .filter(chapter -> chapter.ordinal() < next.ordinal() && chapter.candidateId() != null
                        && !"ADOPTED".equals(chapter.status()))
                .anyMatch(chapter -> !chapter.continuityReady());
        return predecessorPending ? Phase.WAITING_PREDECESSOR : Phase.NEXT_CHAPTER;
    }

    /** 回执 */
    private static ActionReceipt receipt(Row last, long runId) {
        if (last == null) {
            return null;
        }
        ActionReceipt.Status status = switch (last.status()) {
            case "DISPATCHED" -> ActionReceipt.Status.DISPATCHED;
            case "FINISH_VERIFIED" -> ActionReceipt.Status.FINISH_VERIFIED;
            case "APPLIED" -> ActionReceipt.Status.APPLIED;
            case "WAITING_CONFIRMATION" -> ActionReceipt.Status.WAITING_CONFIRMATION;
            default -> null;
        };
        if (status == null || (status == ActionReceipt.Status.DISPATCHED) != (last.childTaskId() != null)) {
            return null;
        }
        return new ActionReceipt(UUID.fromString(last.actionId()), runId,
                status == ActionReceipt.Status.DISPATCHED ? last.childTaskId() : null, status);
    }

    /** remaining令牌 */
    private Long remainingTokens(long bookId) {
        long ceiling = budget.getBook().getMaxTokens();
        if (ceiling <= 0) {
            return null;
        }
        return Math.max(0, ceiling - calls.chargedOrHeld(bookId));
    }
}
