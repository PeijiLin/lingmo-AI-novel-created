package com.linpj.novel.create.pojo.pipeline;

import java.util.List;
import java.util.UUID;

/** 章节卡列表的顺序即阅读章序。 */
public record BookPlanContent(String mainPlot, List<String> characterArcs, String endingDirection,
                              List<ChapterCard> chapters) {
    public record ChapterCard(UUID chapterKey, String title, String objective, String plotTurn,
                              Integer targetWords, String storyTime) {
        public ChapterCard withKey(UUID key) {
            return new ChapterCard(key, title, objective, plotTurn, targetWords, storyTime);
        }
    }

    public BookPlanContent withChapters(List<ChapterCard> cards) {
        return new BookPlanContent(mainPlot, characterArcs, endingDirection, cards);
    }
}
