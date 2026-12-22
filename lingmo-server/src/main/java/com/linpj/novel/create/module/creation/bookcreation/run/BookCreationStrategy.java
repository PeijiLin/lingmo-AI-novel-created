package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;

public interface BookCreationStrategy {
    BookDirectorDecision next(BookCreationDecisionContext context);
}
