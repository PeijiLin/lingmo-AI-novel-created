package com.linpj.novel.create.module.creation.bookcreation.run;

/**
 * 整书创作 run 级 SSE 事件发布器接口。
 *
 * <p>实现方必须保证非阻塞、异常吞吐且事务相关事件在 {@code afterCommit} 后再推送，
 * 绝不影响整书创作主流程或数据库事务。
 */
public interface BookRunEventPublisher {

    /** 发布章节阶段流转事件 */
    void publishStage(long runId, String chapterKey, int ordinal, String stage, String status, int round);

    /** 发布正文增量事件（reset=true 时清空上一轮在途缓冲） */
    void publishDelta(long runId, String chapterKey, int ordinal, String text, boolean reset);

    /** 发布连续性冲突事件（若当前存在活跃事务，将在事务提交后触发） */
    void publishConflict(long runId, String chapterKey, int ordinal, String summary, int issueCount);

    /** 发布作者待办事件（若当前存在活跃事务，将在事务提交后触发） */
    void publishTodo(long runId, String kind, String id, String summary);

    /** 发布单章完成事件并驱逐在途缓冲（若当前存在活跃事务，将在事务提交后触发） */
    void publishChapterDone(long runId, String chapterKey, int ordinal, String status,
                            Long candidateId, int actualWords);

    /** 发布 run 级状态变更事件（若当前存在活跃事务，将在事务提交后触发） */
    void publishRunStatus(long runId, String status, String waitingReason);

    /** 清理指定章节的在途缓冲 */
    void clearChapterBuffer(long runId, String chapterKey);
}
