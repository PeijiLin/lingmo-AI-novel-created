package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.agent.BookDirectorAgent;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.pojo.pipeline.BookDirectorDecision;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A2 自主导演策略：模型在有界回合内产出决策；只在导演执行任务内调用（模型调用不持数据库事务）。 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorStrategy implements BookCreationStrategy {
    private final BookDirectorAgent agent;

    public BookDirectorStrategy(BookDirectorAgent agent) {
        this.agent = agent;
    }

    @Override
    public BookDirectorDecision next(BookCreationDecisionContext context) {
        if (context.role() != DecisionRole.DIRECTOR) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书任务未使用自主导演模式");
        }
        return agent.decide(context);
    }
}
