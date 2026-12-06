package com.linpj.novel.create.pojo.vo;

import com.linpj.novel.create.bookcreation.BookCreationSnapshot.Evidence;
import com.linpj.novel.create.bookcreation.BookContinuity;
import com.linpj.novel.create.pojo.pipeline.BookRunPolicy;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookCreationRunVo(Summary run, List<Chapter> chapters, long totalTokens, Usage usage,
                                Pending pending) {
    public BookCreationRunVo(Summary run, List<Chapter> chapters, long totalTokens, Usage usage) {
        this(run, chapters, totalTokens, usage, null);
    }

    public record Usage(long usedTokens, long reservedTokens, long uncertainTokens) {}

    /** A6：刷新后仍可见的待处理卡点（作者请求 / 规划提案）。 */
    public record Pending(BookCreationAuthorRequestVo authorRequest, BookCreationPlanProposalVo planProposal) {}

    public record Summary(long id, long bookId, long planId, long planVersion, Long sourceRunId, long version,
                          int startOrdinal, int endOrdinal, String status, boolean trialEnabled, boolean trialConfirmed,
                          String waitingReason, String detail, BookRunPolicy policy, List<String> actions,
                          Long successorRunId) {}

    public record Chapter(UUID chapterKey, int ordinal, String status, int attempt, Long executionTaskId,
                          Long candidateId, boolean continuityReady, int targetWords, int actualWords,
                          String failureCode, String failureReason, Instant retryAt,
                          Long adoptedDraftId, Long adoptedContentRevision) {}

    public record Candidate(long id, int revision, String text, ReviewReport review, long snapshotId, String fingerprint,
                            List<Evidence> evidence, Continuity continuity, Long sourceCandidateId,
                            Long draftId, Long expectedContentRevision) {}

    public record CandidateVersion(long id, int revision, Long sourceCandidateId) {}
    public record ExecutionCard(int revision, String card) {}
    public record RewriteImpact(long expectedVersion, long candidateId, int fromOrdinal, int endOrdinal,
                                List<Integer> laterCandidates) {}

    public record Continuity(Long taskId, String status, String failureCode, String failureReason,
                             Instant retryAt, BookContinuity.Report report) {}
}
