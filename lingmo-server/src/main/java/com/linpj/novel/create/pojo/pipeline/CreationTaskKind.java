package com.linpj.novel.create.pojo.pipeline;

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

    private final String resultType;

    CreationTaskKind(String resultType) {
        this.resultType = resultType;
    }

    public String resultType() {
        return resultType;
    }
}
