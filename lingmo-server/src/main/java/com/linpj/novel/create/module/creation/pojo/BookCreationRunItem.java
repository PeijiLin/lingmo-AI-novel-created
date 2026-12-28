package com.linpj.novel.create.module.creation.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

/** 书籍创建运行项目类 */
@TableName("book_creation_run_item")
@Data
public class BookCreationRunItem implements Serializable {

    /** 运行ID */
    private Long runId;

    /** 计划ID */
    private Long planId;

    /** 章节键 */
    private UUID chapterKey;

    /** 状态 */
    private String status;

    /** 当前候选ID */
    private Long currentCandidateId;

    /** 执行任务ID */
    private Long executionTaskId;

    /** 尝试次数 */
    private Integer attempt;

    /** 重试时间 */
    private Date retryAt;

    /** 重写来源候选ID */
    private Long rewriteSourceCandidateId;

    /** 重写Feedback */
    private String rewriteFeedback;
}
