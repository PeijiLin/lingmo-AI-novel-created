package com.linpj.novel.create.module.creation.bookcreation.model;

/** BOOK_REVIEW 执行任务参数：只携带审查行与范围，章节输入由服务按审查行冻结的 digest 组装。 */
public record BookReviewTaskParams(long reviewId, long runId, int startOrdinal, int endOrdinal) {

    public BookReviewTaskParams {
        if (reviewId <= 0 || runId <= 0 || startOrdinal <= 0 || endOrdinal < startOrdinal) {
            throw new IllegalArgumentException("卷末审查任务参数无效");
        }
    }
}
