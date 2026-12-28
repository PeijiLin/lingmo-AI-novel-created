package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonObject;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;

import java.util.UUID;

/** 持有服务端校验后的动作参数。协调器在同一事务内完成校验和执行。 */
public sealed interface ValidatedCreationAction permits BookCreationActionValidator.ApprovedAction {
    /** 动作ID */
    UUID actionId();

    /** 书籍运行ID */
    long bookRunId();

    /** 动作 */
    BookCreationAction action();

    /** 章节 */
    ChapterSlot chapter();

    /** 目标章节键 */
    UUID targetChapterKey();

    /** 目标范围 */
    OrdinalRange targetRange();

    /** 候选修订号 */
    Integer candidateRevision();

    /** 载荷 */
    JsonObject payload();
}
