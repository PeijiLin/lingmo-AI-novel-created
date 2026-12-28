package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.Objects;
import java.util.UUID;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewDigest;

/** 当前动作和权限的事实由服务端装配。 */
public record BookCreationDecisionContext(long bookId, long bookRunId, ExecutionIdentity executionIdentity,
                                          DecisionRole role, BookRunPolicy policy, long planRevision, Long snapshotId,
                                          long blackboardRevision, String inputFingerprint, OrdinalRange targetRange,
                                          ChapterSlot nextChapter, Progress progress, Long remainingTokens,
                                          ActionReceipt lastAction, AuthorReply authorReply, ReviewDigest latestReview) {

    /** 旧构造器兼容：未接入卷末审查的装配路径 ReviewDigest 为 null。 */
    public BookCreationDecisionContext(long bookId, long bookRunId, ExecutionIdentity executionIdentity,
                                       DecisionRole role, BookRunPolicy policy, long planRevision, Long snapshotId,
                                       long blackboardRevision, String inputFingerprint, OrdinalRange targetRange,
                                       ChapterSlot nextChapter, Progress progress, Long remainingTokens,
                                       ActionReceipt lastAction, AuthorReply authorReply) {
        this(bookId, bookRunId, executionIdentity, role, policy, planRevision, snapshotId, blackboardRevision,
                inputFingerprint, targetRange, nextChapter, progress, remainingTokens, lastAction, authorReply, null);
    }
    public BookCreationDecisionContext {
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(targetRange, "targetRange");
        Objects.requireNonNull(progress, "progress");
        if (bookId <= 0 || bookRunId <= 0 || planRevision <= 0 || blackboardRevision < 0
                || inputFingerprint == null || !inputFingerprint.matches("[a-f0-9]{64}")
                || (snapshotId != null && snapshotId <= 0) || (remainingTokens != null && remainingTokens < 0)) {
            throw new IllegalArgumentException("整书决策上下文无效");
        }
        switch (role) {
            case WORKFLOW -> {
                if (policy.executionMode() != BookExecutionMode.WORKFLOW || executionIdentity != null) {
                    throw new IllegalArgumentException("工作流决策身份与策略不匹配");
                }
            }
            case DIRECTOR -> {
                if (policy.executionMode() != BookExecutionMode.AUTONOMOUS || executionIdentity == null
                        || executionIdentity.kind() != CreationTaskKind.BOOK_DIRECTOR
                        || executionIdentity.bookRunId() != bookRunId) {
                    throw new IllegalArgumentException("导演执行身份与父任务不匹配");
                }
            }
        }
        if (lastAction != null && lastAction.bookRunId() != bookRunId) {
            throw new IllegalArgumentException("上次动作回执属于其他父任务");
        }
    }

    /** 判断是否可以生成下一项 */
    public boolean canGenerateNext() {
        if (progress.unresolvedHardProblems() || nextChapter == null || !targetRange.contains(nextChapter.ordinal())
                || (remainingTokens != null && remainingTokens == 0)) {
            return false;
        }
        return switch (progress.phase()) {
            case FIRST_TRIAL -> nextChapter.ordinal() == targetRange.start();
            case NEXT_CHAPTER -> true;
            default -> false;
        };
    }

    /** 判断是否可以完成 */
    public boolean canFinish() {
        return progress.phase() == Phase.RANGE_COMPLETE && progress.allCandidatesValid()
                && progress.allContinuityReady() && !progress.unresolvedHardProblems();
    }

    /** 决策角色枚举 */
    public enum DecisionRole { WORKFLOW, DIRECTOR }

    /** NEXT_CHAPTER 由协调器在前序连续性和试写确认均符合要求时装配。 */
    public enum Phase {
        FIRST_TRIAL, NEXT_CHAPTER, WAITING_TRIAL_CONFIRMATION, WAITING_PREDECESSOR, WAITING_CHILD, RANGE_COMPLETE, BLOCKED
    }

    /** 进度记录类 */
    public record Progress(Phase phase, boolean allCandidatesValid, boolean allContinuityReady, boolean unresolvedHardProblems) {
        public Progress {
            Objects.requireNonNull(phase, "phase");
        }
    }

    /** 序号范围记录类 */
    public record OrdinalRange(int start, int end) {
        public OrdinalRange {
            if (start <= 0 || end < start) {
                throw new IllegalArgumentException("整书任务目标章序无效");
            }
        }

        /** 包含 */
        public boolean contains(int ordinal) {
            return ordinal >= start && ordinal <= end;
        }
    }

    /** 章节槽位记录类 */
    public record ChapterSlot(UUID chapterKey, int ordinal, int nextAttempt) {
        public ChapterSlot {
            Objects.requireNonNull(chapterKey, "chapterKey");
            if (ordinal <= 0 || nextAttempt <= 0) {
                throw new IllegalArgumentException("待写章节或尝试序号无效");
            }
        }
    }

    /** 执行身份记录类 */
    public record ExecutionIdentity(long taskId, long bookRunId, CreationTaskKind kind, long generation) {
        public ExecutionIdentity {
            Objects.requireNonNull(kind, "kind");
            if (taskId <= 0 || bookRunId <= 0 || generation <= 0) {
                throw new IllegalArgumentException("整书执行身份无效");
            }
        }
    }

    /** 作者回复记录类 */
    public record AuthorReply(UUID requestId, ReplyType type, String text, String optionId, String optionLabel) {
        public AuthorReply {
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(type, "type");
        }

        /** 旧构造器兼容：未携带结构化选项。 */
        public AuthorReply(UUID requestId, ReplyType type, String text) {
            this(requestId, type, text, null, null);
        }
    }

    /** 回复类型枚举 */
    public enum ReplyType { ANSWER, APPROVE, REJECT }

    /** L5：最近一次卷末审查的摘要（服务端装配；无审查时为 null）。 */
    public record ReviewDigest(String status, int startOrdinal, int endOrdinal,
                               int blockingCount, int warningCount, int infoCount, String inputFingerprint) {
        public ReviewDigest {
            if (status == null || startOrdinal <= 0 || endOrdinal < startOrdinal
                    || blockingCount < 0 || warningCount < 0 || infoCount < 0) {
                throw new IllegalArgumentException("卷末审查摘要无效");
            }
        }
    }
}
