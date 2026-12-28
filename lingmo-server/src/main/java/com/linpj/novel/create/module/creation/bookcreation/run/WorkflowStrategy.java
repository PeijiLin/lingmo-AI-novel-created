package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/** Workflow策略 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class WorkflowStrategy implements BookCreationStrategy {
    @Override
    public BookDirectorDecision next(BookCreationDecisionContext context) {
        if (context.role() != DecisionRole.WORKFLOW) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书任务未使用工作流模式");
        }
        if (context.canFinish()) {
            return new BookDirectorDecision(BookCreationAction.FINISH, null, context.targetRange(), null,
                    context.blackboardRevision(), context.inputFingerprint(), null, "目标章节已就绪", List.of());
        }
        if (context.canGenerateNext()) {
            return new BookDirectorDecision(BookCreationAction.GENERATE_NEXT, context.nextChapter().chapterKey(), null,
                    null, context.blackboardRevision(), context.inputFingerprint(), null, "生成最早待写章节", List.of());
        }
        throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书任务尚不满足下一步执行条件");
    }
}
