package com.linpj.novel.create.module.creation.pojo;

import java.util.List;
import java.util.UUID;

public record BookAdoptionVo(Long runVersion, List<Adopted> chapters, List<Conflict> conflicts) {
    public record Adopted(UUID chapterKey, int ordinal, long candidateId, int candidateRevision,
                          long draftId, long contentRevision) {}

    public record Conflict(String type, UUID chapterKey, Integer ordinal, Long draftId, Long contentRevision,
                           String message) {}
}
