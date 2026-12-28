package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/** 计划提议数据访问接口 */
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

    /** 插入 */
    Long insert(@Param("proposal") NewProposal proposal);

    /** 按提议ID查找 */
    Row findByProposalId(@Param("proposalId") String proposalId);

    /** 查找待处理 */
    Row findPending(@Param("runId") long runId);

    /** 锁定待处理 */
    Row lockPending(@Param("bookId") long bookId, @Param("runId") long runId,
                    @Param("proposalId") String proposalId);

    /** 解析 */
    int resolve(@Param("id") long id, @Param("version") long version, @Param("status") String status,
                @Param("resolvedBy") Long resolvedBy, @Param("successorPlanId") Long successorPlanId,
                @Param("successorRunId") Long successorRunId, @Param("resolutionNote") String resolutionNote);

    /** 按运行列出 */
    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);

    /** 过期 */
    int expire(@Param("runId") long runId);
}
