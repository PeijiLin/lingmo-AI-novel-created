package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.pipeline.BookCreationAction;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.pojo.pipeline.BookDirectorDecision;
import com.linpj.novel.create.pojo.pipeline.BookRunPolicy.Level;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationActionValidator {
    private final BookCreationPolicyResolver policies;

    public BookCreationActionValidator(BookCreationPolicyResolver policies) {
        this.policies = policies;
    }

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
            default -> throw new BusinessException(ErrorCode.OPERATION_ERROR, "当前执行器尚未接入此整书动作");
        };
        return new ApprovedAction(serverActionId, current.bookRunId(), proposal.action(), chapter);
    }

    private static ChapterSlot validateGeneration(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireEmptyPayload(proposal);
        ChapterSlot next = current.nextChapter();
        if (proposal.targetRange() != null || !current.canGenerateNext()
                || !next.chapterKey().equals(proposal.targetChapterKey())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "目标章节尚不可派发");
        }
        if (current.policy().mode() != CreationMode.STANDARD
                || current.policy().roles().values().stream().anyMatch(role -> role.actualLevel() != Level.L1)) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "当前候选执行器仅支持 STANDARD 档的 L1 路径");
        }
        return next;
    }

    private static void validateFinish(BookCreationDecisionContext current, BookDirectorDecision proposal) {
        requireEmptyPayload(proposal);
        if (proposal.targetChapterKey() != null || !current.targetRange().equals(proposal.targetRange())
                || !current.canFinish()) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "目标范围尚未满足完成条件");
        }
    }

    private static void requireEmptyPayload(BookDirectorDecision proposal) {
        if (proposal.hasPayload() || proposal.candidateRevision() != null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "该整书动作不接收额外载荷或候选版本");
        }
    }

    static final class ApprovedAction implements ValidatedCreationAction {
        private final UUID actionId;
        private final long bookRunId;
        private final BookCreationAction action;
        private final ChapterSlot chapter;

        private ApprovedAction(UUID actionId, long bookRunId, BookCreationAction action, ChapterSlot chapter) {
            this.actionId = actionId;
            this.bookRunId = bookRunId;
            this.action = action;
            this.chapter = chapter;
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
    }
}
