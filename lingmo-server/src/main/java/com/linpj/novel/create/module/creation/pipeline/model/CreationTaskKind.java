package com.linpj.novel.create.module.creation.pipeline.model;

/** 创建任务类别枚举 */
public enum CreationTaskKind {
    LEGACY_CHAPTER("CHAPTER_DRAFT"),
    BOOK_PLANNING("BOOK_PLAN"),
    BOOK_PLAN_EXTENSION("BOOK_PLAN_EXTENSION"),
    BOOK_BIBLE("BOOK_BIBLE"),
    BOOK_VOLUME_PLANNING("VOLUME_PLAN"),
    BOOK_DIRECTOR("DIRECTOR_DECISION"),
    BOOK_CHAPTER("CHAPTER_DRAFT"),
    BOOK_REVIEW("REVIEW_REPORT"),
    BOOK_EXTRACTION("CONTINUITY_RESULT");

    /** 结果类型 */
    private final String resultType;

    CreationTaskKind(String resultType) {
        this.resultType = resultType;
    }

    public String resultType() {
        return resultType;
    }
}
