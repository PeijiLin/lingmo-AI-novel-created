package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;

/** 喂给审查模型的逐章摘要包（不含正文全文；服务端确定性预检结果以 hints 形式附带）。 */
public record VolumeReviewInput(int startOrdinal, int endOrdinal, boolean scopeComplete,
                                List<ChapterDigest> chapters, List<String> deterministicHints) {

    /** 章节概要记录类 */
    public record ChapterDigest(int ordinal, String title, String objective, String plotTurn,
                                int targetWords, int actualWords, String storyTime, String summary,
                                List<Fact> facts) {}

    /** 事实记录类 */
    public record Fact(String kind, String subject, String detail) {}
}
