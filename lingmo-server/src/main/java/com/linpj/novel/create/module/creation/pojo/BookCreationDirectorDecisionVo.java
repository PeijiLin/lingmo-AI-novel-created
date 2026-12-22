package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;
import java.util.List;

/** A2 导演决策查询视图：动作、目标、理由、证据、状态与用量（不含模型隐式思维链）。 */
public record BookCreationDirectorDecisionVo(long id, int round, String action, String targetChapterKey,
                                             Integer targetRangeStart, Integer targetRangeEnd,
                                             Integer candidateRevision, String reason, List<Long> evidenceIds,
                                             String status, Long childTaskId, Long inputTokens,
                                             Long outputTokens, Long totalTokens, String detail,
                                             Instant createdAt) {}
