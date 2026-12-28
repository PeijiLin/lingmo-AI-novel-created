package com.linpj.novel.create.module.creation.pojo;

import java.util.List;
import java.util.UUID;

/** 书籍采纳VO记录类 */
public record BookAdoptionVo(Long runVersion, List<Adopted> chapters, List<Conflict> conflicts) {
    /** 已采纳记录类 */
    public record Adopted(UUID chapterKey, int ordinal, long candidateId, int candidateRevision,
                          long draftId, long contentRevision) {}

    /** 冲突记录类 */
    public record Conflict(String type, UUID chapterKey, Integer ordinal, Long draftId, Long contentRevision,
                           String message) {}
}
