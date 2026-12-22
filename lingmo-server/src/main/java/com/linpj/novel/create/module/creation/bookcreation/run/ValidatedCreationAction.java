package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;

import java.util.UUID;

/** 持有服务端校验后的动作参数。协调器在同一事务内完成校验和执行。 */
public sealed interface ValidatedCreationAction permits BookCreationActionValidator.ApprovedAction {
    UUID actionId();

    long bookRunId();

    BookCreationAction action();

    ChapterSlot chapter();

    UUID targetChapterKey();

    OrdinalRange targetRange();

    Integer candidateRevision();

    JsonObject payload();
}
