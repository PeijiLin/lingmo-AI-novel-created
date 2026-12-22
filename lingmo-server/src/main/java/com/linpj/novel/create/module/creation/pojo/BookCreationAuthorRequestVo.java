package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;
import java.util.List;
import com.linpj.novel.create.module.user.pojo.AuthorOption;

/** A4 作者卡点视图：问询/授权、绑定位置、选项、答复与消费状态。 */
public record BookCreationAuthorRequestVo(long id, String requestId, long runId, Long decisionId,
                                          String originRole, Long executionTaskId, String nodeId, Integer attempt,
                                          Long snapshotId, Integer suspendedStepNo, Long candidateId,
                                          String requestType, String question, String status, long version,
                                          String replyType, String replyText, Instant repliedAt,
                                          Instant consumedAt, Instant createdAt,
                                          String intro, List<AuthorOption> options, boolean allowOther,
                                          String replyOptionId) {}
