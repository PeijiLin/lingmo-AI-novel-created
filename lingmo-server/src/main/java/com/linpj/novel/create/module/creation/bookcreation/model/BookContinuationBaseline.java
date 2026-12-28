package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;

/** 书籍续写基线记录类 */
public record BookContinuationBaseline(int startOrdinal, List<DraftRef> prefix, List<DraftRef> placeholders) {
    /** 草稿Ref记录类 */
    public record DraftRef(long draftId, int ordinal, long contentRevision) {
    }

    /** 空 */
    public static BookContinuationBaseline empty() {
        return new BookContinuationBaseline(1, List.of(), List.of());
    }
}
