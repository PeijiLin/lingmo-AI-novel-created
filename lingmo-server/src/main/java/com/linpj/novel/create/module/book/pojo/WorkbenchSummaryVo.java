package com.linpj.novel.create.module.book.pojo;

import java.time.Instant;
import java.util.List;

/** 作者工作台批量摘要视图对象。 */
public record WorkbenchSummaryVo(Long lastEditedBookId, List<BookSummary> items) {

    /** 单本作品摘要。 */
    public record BookSummary(long bookId, int chapterCount, long totalWordCount,
                              LatestChapter latestChapter, ActiveRun activeRun) {
    }

    /** 最新更新草稿摘要。 */
    public record LatestChapter(long chapterId, int number, String title,
                                int wordCount, Instant updatedTime) {
    }

    /** 进行中整书创作运行摘要。 */
    public record ActiveRun(long runId, String status, String waitingReason,
                            int startOrdinal, int endOrdinal, int totalChapters,
                            int completedChapters, int adoptedChapters, int blockedChapters) {
    }
}
