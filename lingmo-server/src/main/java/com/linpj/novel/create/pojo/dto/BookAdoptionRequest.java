package com.linpj.novel.create.pojo.dto;

import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public record BookAdoptionRequest(long expectedVersion, List<Selection> chapters) {
    /**
     * 采用选择。workingRevision 可选：由章节创作台发起时携带，表示采用该工作副本版本，
     * 服务端会读取工作副本正文并校验审校状态；为空时沿用候选正文（既有整书工作台行为）。
     */
    public record Selection(UUID chapterKey, long candidateId, int candidateRevision,
                            Long draftId, Long expectedContentRevision, Long workingRevision) {
        /** 兼容构造：不指定工作副本。 */
        public Selection(UUID chapterKey, long candidateId, int candidateRevision,
                         Long draftId, Long expectedContentRevision) {
            this(chapterKey, candidateId, candidateRevision, draftId, expectedContentRevision, null);
        }
    }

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
                    || (chapter.workingRevision() != null && chapter.workingRevision() <= 0)
                    || (chapter.draftId() == null) != (chapter.expectedContentRevision() == null)
                    || (chapter.draftId() != null && (chapter.draftId() <= 0 || chapter.expectedContentRevision() <= 0))) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "章节、候选或目标版本参数无效");
            }
        }
    }
}
