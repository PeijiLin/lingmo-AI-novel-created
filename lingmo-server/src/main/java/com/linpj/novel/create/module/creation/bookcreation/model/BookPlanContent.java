package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;
import java.util.UUID;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;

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
        /** 键 */
        public VolumeSummary withKey(UUID key) {
            return new VolumeSummary(key, volumeNo, startOrdinal, endOrdinal, goal, mainConflict, turn,
                    endChange, nextCondition, status);
        }
    }

    /**
     * 章节卡。qualityMode 为 L6 重点章提档：null = 跟随任务质量档（STANDARD），
     * 仅允许 REFINED/PRECISE（服务端在生成净化与确认校验时强制）。
     */
    public record ChapterCard(UUID chapterKey, String title, String objective, String plotTurn,
                              Integer targetWords, String storyTime, CreationMode qualityMode) {

        /** 旧构造器兼容：未提档章卡。 */
        public ChapterCard(UUID chapterKey, String title, String objective, String plotTurn,
                           Integer targetWords, String storyTime) {
            this(chapterKey, title, objective, plotTurn, targetWords, storyTime, null);
        }

        /** 键 */
        public ChapterCard withKey(UUID key) {
            return new ChapterCard(key, title, objective, plotTurn, targetWords, storyTime, qualityMode);
        }

        /** Quality */
        public ChapterCard withQuality(CreationMode quality) {
            return new ChapterCard(chapterKey, title, objective, plotTurn, targetWords, storyTime, quality);
        }
    }

    /** 章节 */
    public BookPlanContent withChapters(List<ChapterCard> cards) {
        return new BookPlanContent(mainPlot, characterArcs, endingDirection, volumes, cards);
    }

    /** 卷 */
    public BookPlanContent withVolumes(List<VolumeSummary> volumeSummaries) {
        return new BookPlanContent(mainPlot, characterArcs, endingDirection, volumeSummaries, chapters);
    }
}
