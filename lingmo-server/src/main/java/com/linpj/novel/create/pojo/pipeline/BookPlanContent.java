package com.linpj.novel.create.pojo.pipeline;

import java.util.List;
import java.util.UUID;

/** 章节卡列表（按阅读顺序）与可选的卷概要。 */
public record BookPlanContent(String mainPlot, List<String> characterArcs, String endingDirection,
                              List<VolumeSummary> volumes, List<ChapterCard> chapters) {

    public BookPlanContent {
        volumes = volumes == null ? List.of() : List.copyOf(volumes);
    }

    /** 旧构造器兼容：无卷概要的规划。 */
    public BookPlanContent(String mainPlot, List<String> characterArcs, String endingDirection,
                           List<ChapterCard> chapters) {
        this(mainPlot, characterArcs, endingDirection, List.of(), chapters);
    }

    /**
     * 分卷概要（L1）：卷键稳定；区间为连续章序；后续卷未细化时只保留目标/转折/承接条件。
     */
    public record VolumeSummary(UUID volumeKey, Integer volumeNo, Integer startOrdinal, Integer endOrdinal,
                                String goal, String mainConflict, String turn, String endChange,
                                String nextCondition, String status) {
        public VolumeSummary withKey(UUID key) {
            return new VolumeSummary(key, volumeNo, startOrdinal, endOrdinal, goal, mainConflict, turn,
                    endChange, nextCondition, status);
        }
    }

    public record ChapterCard(UUID chapterKey, String title, String objective, String plotTurn,
                              Integer targetWords, String storyTime) {
        public ChapterCard withKey(UUID key) {
            return new ChapterCard(key, title, objective, plotTurn, targetWords, storyTime);
        }
    }

    public BookPlanContent withChapters(List<ChapterCard> cards) {
        return new BookPlanContent(mainPlot, characterArcs, endingDirection, volumes, cards);
    }

    public BookPlanContent withVolumes(List<VolumeSummary> volumeSummaries) {
        return new BookPlanContent(mainPlot, characterArcs, endingDirection, volumeSummaries, chapters);
    }
}
