package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext;
import com.linpj.novel.create.pojo.pipeline.BookDirectorDecision;

public interface BookCreationStrategy {
    BookDirectorDecision next(BookCreationDecisionContext context);
}
