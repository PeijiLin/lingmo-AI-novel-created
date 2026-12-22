package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;

/** A4 规划变更提案视图：差异、理由、影响与裁定结果。 */
public record BookCreationPlanProposalVo(long id, String proposalId, long runId, Long decisionId,
                                         long basePlanId, long basePlanVersion, String diff, String reason,
                                         String impact, String status, long version, Instant resolvedAt,
                                         Long successorPlanId, Long successorRunId, Instant createdAt,
                                         String resolutionNote) {}
