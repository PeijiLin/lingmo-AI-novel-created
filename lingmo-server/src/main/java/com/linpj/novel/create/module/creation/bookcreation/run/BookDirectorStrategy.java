package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.creation.agent.BookDirectorAgent;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;

/** A2 自主导演策略：模型在有界回合内产出决策；只在导演执行任务内调用（模型调用不持数据库事务）。 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorStrategy implements BookCreationStrategy {
    /** 智能体 */
    private final BookDirectorAgent agent;
    /** 用户模型引用解析（setter 注入；缺位保持平台路径） */
    private BookModelRefResolver modelRefs;

    public BookDirectorStrategy(BookDirectorAgent agent) {
        this.agent = agent;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModelRefs(BookModelRefResolver modelRefs) {
        this.modelRefs = modelRefs;
    }

    @Override
    public BookDirectorDecision next(BookCreationDecisionContext context) {
        if (context.role() != DecisionRole.DIRECTOR) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书任务未使用自主导演模式");
        }
        var modelRef = modelRefs == null ? null
                : modelRefs.resolveForBook(context.bookId(),
                        context.policy() == null ? null : context.policy().mode());
        return agent.decide(context, modelRef);
    }
}
