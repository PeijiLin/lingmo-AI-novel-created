package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.Evidence;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookRunPolicy;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookCreationRunVo(Summary run, List<Chapter> chapters, long totalTokens, Usage usage,
                                Pending pending, RagWarning ragWarning) {
    public BookCreationRunVo(Summary run, List<Chapter> chapters, long totalTokens, Usage usage,
                             Pending pending) {
        this(run, chapters, totalTokens, usage, pending, null);
    }

    public BookCreationRunVo(Summary run, List<Chapter> chapters, long totalTokens, Usage usage) {
        this(run, chapters, totalTokens, usage, null, null);
    }

    public record Usage(long usedTokens, long reservedTokens, long uncertainTokens) {}

    /** 书级 RAG 警告：Embedding 鉴权失败等确定性故障（null 表示当前无警告）。 */
    public record RagWarning(String code, String message, Instant at) {}

    /** A6：刷新后仍可见的待处理卡点（作者请求 / 规划提案）。 */
    public record Pending(BookCreationAuthorRequestVo authorRequest, BookCreationPlanProposalVo planProposal) {}

    public record Summary(long id, long bookId, long planId, long planVersion, Long sourceRunId, long version,
                          int startOrdinal, int endOrdinal, String status, boolean trialEnabled, boolean trialConfirmed,
                          String waitingReason, String detail, BookRunPolicy policy, List<String> actions,
                          Long successorRunId) {}

    public record Chapter(UUID chapterKey, int ordinal, String status, int attempt, Long executionTaskId,
                          Long candidateId, boolean continuityReady, int targetWords, int actualWords,
                          String failureCode, String failureReason, Instant retryAt,
                          Long adoptedDraftId, Long adoptedContentRevision,
                          String qualityMode, long tokensUsed, String currentStage) {

        /** 旧构造器兼容：未提档展示路径。 */
        public Chapter(UUID chapterKey, int ordinal, String status, int attempt, Long executionTaskId,
                       Long candidateId, boolean continuityReady, int targetWords, int actualWords,
                       String failureCode, String failureReason, Instant retryAt,
                       Long adoptedDraftId, Long adoptedContentRevision) {
            this(chapterKey, ordinal, status, attempt, executionTaskId, candidateId, continuityReady,
                    targetWords, actualWords, failureCode, failureReason, retryAt,
                    adoptedDraftId, adoptedContentRevision, null, 0L, null);
        }

        /** 旧构造器兼容：无当前阶段（活动接口上线前的测试/调用方）。 */
        public Chapter(UUID chapterKey, int ordinal, String status, int attempt, Long executionTaskId,
                       Long candidateId, boolean continuityReady, int targetWords, int actualWords,
                       String failureCode, String failureReason, Instant retryAt,
                       Long adoptedDraftId, Long adoptedContentRevision, String qualityMode, long tokensUsed) {
            this(chapterKey, ordinal, status, attempt, executionTaskId, candidateId, continuityReady,
                    targetWords, actualWords, failureCode, failureReason, retryAt,
                    adoptedDraftId, adoptedContentRevision, qualityMode, tokensUsed, null);
        }
    }

    public record Candidate(long id, int revision, String text, ReviewReport review, long snapshotId, String fingerprint,
                            List<Evidence> evidence, Continuity continuity, Long sourceCandidateId,
                            Long draftId, Long expectedContentRevision) {}

    public record CandidateVersion(long id, int revision, Long sourceCandidateId) {}
    public record ExecutionCard(int revision, String card) {}
    public record RewriteImpact(long expectedVersion, long candidateId, int fromOrdinal, int endOrdinal,
                                List<Integer> laterCandidates, List<DependencyEvidence> evidence,
                                boolean conservative) {
        /** 旧构造器兼容：无依赖证据时按保守失效展示。 */
        public RewriteImpact(long expectedVersion, long candidateId, int fromOrdinal, int endOrdinal,
                             List<Integer> laterCandidates) {
            this(expectedVersion, candidateId, fromOrdinal, endOrdinal, laterCandidates, List.of(), true);
        }
    }

    /** L3 影响证据：受影响的章与原因（依赖传播或无账本保守失效）。 */
    public record DependencyEvidence(int ordinal, String reason) {}

    public record Continuity(Long taskId, String status, String failureCode, String failureReason,
                             Instant retryAt, BookContinuity.Report report) {}
}
