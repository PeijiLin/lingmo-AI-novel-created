package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;

public record BookContinuationBaseline(int startOrdinal, List<DraftRef> prefix, List<DraftRef> placeholders) {
    public record DraftRef(long draftId, int ordinal, long contentRevision) {
    }

    public static BookContinuationBaseline empty() {
        return new BookContinuationBaseline(1, List.of(), List.of());
    }
}
