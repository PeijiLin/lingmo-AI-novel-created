package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
public interface PlanProposalMapper {

    record NewProposal(long runId, Long decisionId, long basePlanId, long basePlanVersion, String proposalId,
                       String diff, String reason, String impact) {}

    record Row(long id, String proposalId, long runId, Long decisionId, long basePlanId, long basePlanVersion,
               String diff, String reason, String impact, String status, long version, Long resolvedBy,
               Instant resolvedAt, Long successorPlanId, Long successorRunId, Instant createdAt,
               String resolutionNote) {
        @AutomapConstructor
        public Row {}

        /** 旧构造器兼容：裁定备注上线前的测试与调用方。 */
        public Row(long id, String proposalId, long runId, Long decisionId, long basePlanId, long basePlanVersion,
                   String diff, String reason, String impact, String status, long version, Long resolvedBy,
                   Instant resolvedAt, Long successorPlanId, Long successorRunId, Instant createdAt) {
            this(id, proposalId, runId, decisionId, basePlanId, basePlanVersion, diff, reason, impact, status,
                    version, resolvedBy, resolvedAt, successorPlanId, successorRunId, createdAt, null);
        }
    }

    Long insert(@Param("proposal") NewProposal proposal);

    Row findByProposalId(@Param("proposalId") String proposalId);

    Row findPending(@Param("runId") long runId);

    Row lockPending(@Param("bookId") long bookId, @Param("runId") long runId,
                    @Param("proposalId") String proposalId);

    int resolve(@Param("id") long id, @Param("version") long version, @Param("status") String status,
                @Param("resolvedBy") Long resolvedBy, @Param("successorPlanId") Long successorPlanId,
                @Param("successorRunId") Long successorRunId, @Param("resolutionNote") String resolutionNote);

    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);

    int expire(@Param("runId") long runId);
}
