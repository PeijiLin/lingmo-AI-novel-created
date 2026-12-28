package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;

/**
 * SSE stage 事件 data 载荷（设计 4.3 协议）
 *
 * 示例：
 *   event: stage  data: {"code":"WRITING","status":"STARTED","index":2,"total":4}
 *   event: stage  data: {"code":"WRITING","status":"REVISION","round":1}
 *   event: stage  data: {"code":"COMPLETED","degraded":false,"usage":{...}}
 *   event: stage  data: {"code":"FAILED","error":"..."}
 *
 * @author HL
 */
@Data
public class StageEvent implements Serializable {

    /** 阶段编码：PLANNING / WRITING / CRITIC / POLISHING / COMPLETED / FAILED */
    private String code;

    /** 阶段状态：STARTED / REVISION / COMPLETED / FAILED */
    private String status;

    /** 阶段序号（从 1 开始） */
    private Integer index;

    /** 阶段总数 */
    private Integer total;

    /** 重写轮次（仅 REVISION 状态携带） */
    private Integer round;

    /** 是否发生降级（仅 COMPLETED 携带） */
    private Boolean degraded;

    /** 用量统计（仅 COMPLETED 携带） */
    private StageUsage usage;

    /** 失败原因（仅 FAILED 携带） */
    private String error;

    /**
     * 草稿态标记（仅 STARTED 携带；M5-F3 / B6-2）：
     * true = 本阶段内容以草稿实时下发，终稿将以 REVISION 信号整体替换客户端缓冲
     * （Polisher 润色流：作者实时看到润色过程，最终以复核+gate 后的版本为准）
     */
    private Boolean draft;

    /** 本次运行的 taskId（仅 COMPLETED 携带，供预览拉取大纲产物） */
    private Long taskId;

    /** 六维评审摘要（仅 CRITIC / REVIEW 携带，供前端墨评横条展示） */
    private ReviewDigest review;

    /** 断点续写标记（仅续写/恢复稿的 REVISION 携带 true，供前端区分续写与普通回锋；未标记为 null） */
    private Boolean resume;

    /** started */
    public static StageEvent started(StageCode code, int index, int total) {
        StageEvent event = new StageEvent();
        event.setCode(code.name());
        event.setStatus("STARTED");
        event.setIndex(index);
        event.setTotal(total);
        return event;
    }

    /** 草稿态阶段开始（F3：内容实时下发 + 终稿以 REVISION 替换） */
    public static StageEvent draft(StageCode code, int index, int total) {
        StageEvent event = started(code, index, total);
        event.setDraft(Boolean.TRUE);
        return event;
    }

    /** Critic 完成后的六维评审事件：不推进阶段，只补充可读的分维摘要 */
    public static StageEvent review(ReviewReport report) {
        StageEvent event = new StageEvent();
        event.setCode(StageCode.CRITIC.name());
        event.setStatus("REVIEW");
        event.setReview(ReviewDigest.from(report));
        return event;
    }

    /** 修订号 */
    public static StageEvent revision(StageCode code, int round) {
        return revision(code, round, false);
    }

    /** 带续写标记的 REVISION（断点续写/恢复稿路径置 true，普通回锋不带字段） */
    public static StageEvent revision(StageCode code, int round, boolean resume) {
        StageEvent event = new StageEvent();
        event.setCode(code.name());
        event.setStatus("REVISION");
        event.setRound(round);
        if (resume) {
            event.setResume(Boolean.TRUE);
        }
        return event;
    }

    /** 已完成 */
    public static StageEvent completed(boolean degraded, StageUsage usage) {
        return completed(degraded, usage, null);
    }

    /** 已完成 */
    public static StageEvent completed(boolean degraded, StageUsage usage, Long taskId) {
        StageEvent event = new StageEvent();
        event.setCode(StageCode.COMPLETED.name());
        event.setStatus("COMPLETED");
        event.setDegraded(degraded);
        event.setUsage(usage);
        event.setTaskId(taskId);
        return event;
    }

    /** 失败的 */
    public static StageEvent failed(String error) {
        StageEvent event = new StageEvent();
        event.setCode(StageCode.FAILED.name());
        event.setStatus("FAILED");
        event.setError(error);
        return event;
    }
}
