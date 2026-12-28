package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy.Level;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorOptions;

/** 书籍创建动作校验器 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationActionValidator {
    /** 策略 */
    private final BookCreationPolicyResolver policies;
    /** 书籍创建运行数据访问接口 */
    private final com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper runs;
    /** 卡片 */
    private final com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper cards;

    public BookCreationActionValidator(BookCreationPolicyResolver policies,
                                       com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper runs,
                                       com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper cards) {
        this.policies = policies;
        this.runs = runs;
        this.cards = cards;
    }

    /** 校验 */
    public ValidatedCreationAction validate(BookCreationDecisionContext current, BookDirectorDecision proposal,
                                            UUID serverActionId) {
        if (proposal == null || proposal.action() == null || serverActionId == null
                || proposal.reason() == null || proposal.reason().isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "缺少整书动作或动作理由");
        }
        policies.requireModeAvailable(current.policy().executionMode());
        if (proposal.expectedBlackboardRevision() != current.blackboardRevision()
                || !current.inputFingerprint().equals(proposal.inputFingerprint())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书决策依据已过期");
        }

        ChapterSlot chapter = switch (proposal.action()) {
            case GENERATE_NEXT -> validateGeneration(current, proposal);
            case FINISH -> {
                validateFinish(current, proposal);
                yield null;
            }
            case REFINE_CHAPTER -> validateRefine(current, proposal);
            case REWRITE_CHAPTER -> {
                validateRewrite(current, proposal);
                yield null;
            }
            case REVIEW_RANGE -> {
                validateReview(current, proposal);
                yield null;
            }
            case PROPOSE_PLAN_CHANGE -> {
                validateProposal(current, proposal);
                yield null;
            }
            case ASK_AUTHOR -> {
                validateAsk(current, proposal);
                yield null;
            }
        };
        return new ApprovedAction(serverActionId, current.bookRunId(), proposal, chapter);
    }

    /** 校验生成 */
    private static ChapterSlot validateGeneration(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireEmptyPayload(proposal);
        ChapterSlot next = current.nextChapter();
        if (proposal.targetRange() != null || !current.canGenerateNext()
                || next == null || !next.chapterKey().equals(proposal.targetChapterKey())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "目标章节尚不可派发");
        }
        if (current.policy().mode() != CreationMode.STANDARD
                || current.policy().roles().values().stream().anyMatch(role -> role.actualLevel() != Level.L1)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "当前候选执行器仅支持 STANDARD 档的 L1 路径");
        }
        return next;
    }

    /** 校验完成 */
    private static void validateFinish(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireEmptyPayload(proposal);
        if (proposal.targetChapterKey() != null || !current.targetRange().equals(proposal.targetRange())
                || !current.canFinish()) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "目标范围尚未满足完成条件");
        }
    }

    /** 校验精修 */
    private ChapterSlot validateRefine(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireDirector(current);
        ChapterSlot next = current.nextChapter();
        if (proposal.targetRange() != null || proposal.candidateRevision() != null || next == null
                || next.nextAttempt() != 1 || !next.chapterKey().equals(proposal.targetChapterKey())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "只能细化最早待写且尚未尝试的章节");
        }
        JsonObject payload = proposal.payload();
        if (payload == null || payload.isEmpty() || !isCardPatch(payload)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "章节细化缺少章卡字段");
        }
        var latest = cards.latestCard(current.bookRunId(), next.chapterKey().toString());
        if (latest != null && latest.revision() > 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "本章章卡已细化，最多细化一次");
        }
        return next;
    }

    /** 校验重写 */
    private static void validateRewrite(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireDirector(current);
        if (proposal.targetChapterKey() == null || proposal.targetRange() != null
                || proposal.candidateRevision() == null || proposal.candidateRevision() <= 0
                || !hasText(proposal.payload(), "feedback")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "定向重写需要目标章节、候选版本和反馈");
        }
    }

    /** 校验评审 */
    private void validateReview(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireDirector(current);
        OrdinalRange range = proposal.targetRange();
        if (proposal.targetChapterKey() != null || range == null || range.start() < current.targetRange().start()
                || range.end() > current.targetRange().end() || proposal.hasPayload()) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "检查范围必须在本次任务范围内");
        }
        // L5：范围章节必须全部就绪（已采用或候选连续性复核通过），执行事务内不抛业务异常。
        var byOrdinal = new java.util.HashMap<Integer, com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter>();
        for (var chapter : runs.chapters(current.bookRunId())) {
            byOrdinal.put(chapter.ordinal(), chapter);
        }
        for (int ordinal = range.start(); ordinal <= range.end(); ordinal++) {
            var chapter = byOrdinal.get(ordinal);
            boolean ready = chapter != null && ("ADOPTED".equals(chapter.status())
                    || ("READY".equals(chapter.status()) && chapter.candidateId() != null
                    && chapter.continuityReady()
                    && !com.linpj.novel.create.common.utils.ChapterText.isEmpty(chapter.content())));
            if (!ready) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR,
                        "审查范围包含尚未就绪的章节（第 " + ordinal + " 章）");
            }
        }
    }

    /** 校验提议 */
    private static void validateProposal(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireDirector(current);
        if (proposal.targetChapterKey() != null || proposal.targetRange() != null
                || proposal.candidateRevision() != null || proposal.payload() == null || proposal.payload().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "规划变更提案需要差异载荷");
        }
    }

    /** 校验询问 */
    private static void validateAsk(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireDirector(current);
        if (proposal.targetChapterKey() != null || proposal.targetRange() != null
                || proposal.candidateRevision() != null || !hasText(proposal.payload(), "question")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "作者问询需要问题内容");
        }
        JsonObject payload = proposal.payload();
        if (payload.has("options") && !payload.get("options").isJsonNull()) {
            AuthorOptions.validateAndParse(payload.get("options"));
        }
        if (payload.has("allowOther") && !payload.get("allowOther").isJsonNull()) {
            var allow = payload.get("allowOther");
            if (!allow.isJsonPrimitive() || !allow.getAsJsonPrimitive().isBoolean()) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "allowOther 必须是布尔值");
            }
        }
        if (payload.has("message") && !payload.get("message").isJsonNull()) {
            var message = payload.get("message");
            if (!message.isJsonPrimitive() || !message.getAsJsonPrimitive().isString()
                    || message.getAsString().length() > 500) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "问询开场说明无效（最多 500 字符）");
            }
        }
    }

    /** 确保导演 */
    private static void requireDirector(BookCreationDecisionContext current) {
        if (current.role() != DecisionRole.DIRECTOR) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "该整书动作仅由导演策略产生");
        }
    }

    /** 判断是否卡片修补 */
    private static boolean isCardPatch(JsonObject payload) {
        for (String field : new String[]{"title", "objective", "plotTurn", "storyTime"}) {
            if (payload.has(field)) {
                var value = payload.get(field);
                if (!value.isJsonPrimitive() || value.getAsString().isBlank()) {
                    return false;
                }
            }
        }
        if (payload.has("targetWords")) {
            var value = payload.get("targetWords");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || value.getAsInt() <= 0) {
                return false;
            }
        }
        return true;
    }

    /** 判断是否拥有文本 */
    private static boolean hasText(JsonObject payload, String field) {
        return payload != null && payload.has(field) && payload.get(field).isJsonPrimitive()
                && !payload.get(field).getAsString().isBlank();
    }

    /** 确保空载荷 */
    private static void requireEmptyPayload(BookDirectorDecision proposal) {
        if (proposal.hasPayload() || proposal.candidateRevision() != null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "该整书动作不接收额外载荷或候选版本");
        }
    }

    /** 已批准动作类 */
    public static final class ApprovedAction implements ValidatedCreationAction {
        /** 动作ID */
        private final UUID actionId;
        /** 书籍运行ID */
        private final long bookRunId;
        /** 动作 */
        private final BookCreationAction action;
        /** 章节 */
        private final ChapterSlot chapter;
        /** 目标章节键 */
        private final UUID targetChapterKey;
        /** 目标范围 */
        private final OrdinalRange targetRange;
        /** 候选修订号 */
        private final Integer candidateRevision;
        /** 载荷 */
        private final JsonObject payload;

        private ApprovedAction(UUID actionId, long bookRunId, BookDirectorDecision proposal, ChapterSlot chapter) {
            this.actionId = actionId;
            this.bookRunId = bookRunId;
            this.action = proposal.action();
            this.chapter = chapter;
            this.targetChapterKey = proposal.targetChapterKey();
            this.targetRange = proposal.targetRange();
            this.candidateRevision = proposal.candidateRevision();
            this.payload = proposal.payload();
        }

        public UUID actionId() {
            return actionId;
        }

        public long bookRunId() {
            return bookRunId;
        }

        public BookCreationAction action() {
            return action;
        }

        public ChapterSlot chapter() {
            return chapter;
        }

        public UUID targetChapterKey() {
            return targetChapterKey;
        }

        public OrdinalRange targetRange() {
            return targetRange;
        }

        public Integer candidateRevision() {
            return candidateRevision;
        }

        public JsonObject payload() {
            return payload == null ? null : payload.deepCopy();
        }
    }
}
