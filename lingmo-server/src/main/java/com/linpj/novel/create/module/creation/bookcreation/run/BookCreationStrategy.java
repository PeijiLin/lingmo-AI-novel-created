package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;

/** 书籍创建策略 */
public interface BookCreationStrategy {
    /** 下一项 */
    BookDirectorDecision next(BookCreationDecisionContext context);
}
