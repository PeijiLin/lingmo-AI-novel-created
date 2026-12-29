package com.linpj.novel.create.module.creation.bookcreation.run;

import java.util.List;

/**
 * 整书创作 run 级 SSE 流式事件名常量与载荷定义。
 */
public final class BookRunStreamEvent {
    /** 订阅初始快照事件名 */
    public static final String SNAPSHOT = "snapshot";
    /** 章节阶段流转事件名 */
    public static final String STAGE = "stage";
    /** 正文增量流事件名 */
    public static final String DELTA = "delta";
    /** 连续性冲突事件名 */
    public static final String CONFLICT = "conflict";
    /** 待办事项事件名 */
    public static final String TODO = "todo";
    /** 单章完成事件名 */
    public static final String CHAPTER_DONE = "chapter_done";
    /** 运行状态变更事件名 */
    public static final String RUN_STATUS = "run_status";

    private BookRunStreamEvent() {
    }

    /** 快照中的单章在途缓冲状态 */
    public record ChapterSnapshot(
            String chapterKey,
            int ordinal,
            String stage,
            String status,
            int round,
            String text,
            int wordCount
    ) {
    }

    /** 初始快照载荷 */
    public record SnapshotPayload(
            long runId,
            List<ChapterSnapshot> chapters,
            long ts
    ) {
    }

    /** 章节阶段事件载荷 */
    public record StagePayload(
            long runId,
            String chapterKey,
            int ordinal,
            String stage,
            String status,
            int round,
            long ts
    ) {
    }

    /** 文本增量事件载荷 */
    public record DeltaPayload(
            long runId,
            String chapterKey,
            int ordinal,
            String text,
            boolean reset,
            long ts
    ) {
    }

    /** 连续性冲突事件载荷 */
    public record ConflictPayload(
            long runId,
            String chapterKey,
            int ordinal,
            String summary,
            int issueCount,
            long ts
    ) {
    }

    /** 待办事项事件载荷 */
    public record TodoPayload(
            long runId,
            String kind,
            String id,
            String summary,
            long ts
    ) {
    }

    /** 单章完成事件载荷 */
    public record ChapterDonePayload(
            long runId,
            String chapterKey,
            int ordinal,
            String status,
            Long candidateId,
            int actualWords,
            long ts
    ) {
    }

    /** 运行状态变更事件载荷 */
    public record RunStatusPayload(
            long runId,
            String status,
            String waitingReason,
            long ts
    ) {
    }
}
