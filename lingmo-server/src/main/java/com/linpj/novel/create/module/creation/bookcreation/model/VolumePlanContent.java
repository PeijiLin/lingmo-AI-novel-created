package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;

import java.util.List;

/** L1 卷细化模型产出：本卷概要字段 + 恰好覆盖本卷章序的章节卡。 */
public record VolumePlanContent(Integer schemaVersion, String goal, String mainConflict, String turn,
                                String endChange, String nextCondition, List<ChapterCard> chapters) {
    public VolumePlanContent {
        chapters = chapters == null ? List.of() : List.copyOf(chapters);
    }
}
