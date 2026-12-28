package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 书籍采纳请求记录类 */
public record BookAdoptionRequest(long expectedVersion, List<Selection> chapters) {
    /** Selection记录类 */
    public record Selection(UUID chapterKey, long candidateId, int candidateRevision,
                            Long draftId, Long expectedContentRevision) {}

    /** 校验 */
    public void validate() {
        if (expectedVersion <= 0 || chapters == null || chapters.isEmpty() || chapters.size() > 12) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "采用须携带任务版本及 1 至 12 个连续章节");
        }
        var keys = new HashSet<UUID>();
        var candidates = new HashSet<Long>();
        for (var chapter : chapters) {
            if (chapter == null || chapter.chapterKey() == null || !keys.add(chapter.chapterKey())
                    || chapter.candidateId() <= 0 || !candidates.add(chapter.candidateId())
                    || chapter.candidateRevision() <= 0
                    || (chapter.draftId() == null) != (chapter.expectedContentRevision() == null)
                    || (chapter.draftId() != null && (chapter.draftId() <= 0 || chapter.expectedContentRevision() <= 0))) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "章节、候选或目标版本参数无效");
            }
        }
    }
}
