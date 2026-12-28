package com.linpj.novel.create.module.creation.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 创作任务（一次管道执行的记录：状态推进 + token/耗时埋点，为成本面板打底；异步模式作为幂等栅栏）
 * @TableName creation_task
 *
 * @author HL
 */
@TableName(value = "creation_task", autoResultMap = true)
@Data
public class CreationTask implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 书籍ID */
    private Long bookId;

    /** 章节ID */
    private Long chapterId;

    /** 书籍运行ID */
    private Long bookRunId;

    /** 书籍计划ID */
    private Long bookPlanId;

    /** 书籍执行键 */
    private String bookExecutionKey;

    /** 书籍重试时间 */
    private Date bookRetryAt;

    /** 书籍失败编码 */
    private String bookFailureCode;

    /** 书籍PreMetering令牌 */
    private Long bookPreMeteringTokens;

    /** 书籍手动生成 */
    private Long bookManualGeneration;

    /** 任务类别 */
    private CreationTaskKind taskKind;

    /** 执行生成 */
    private Long executionGeneration;

    /** 租约Until */
    private Date leaseUntil;

    /** 心跳时间 */
    private Date heartbeatAt;

    /** FAST / STANDARD / REFINED / PRECISE */
    private String mode;

    /** PENDING / RUNNING / COMPLETED / FAILED / CANCELLED（异步模式作为幂等栅栏） */
    private String status;

    /** 当前推进到的阶段（断点续跑预留） */
    private String currentStage;

    /** 是否发生降级 */
    private Boolean degraded;

    /** 全程 LLM token 用量 */
    private Integer totalTokens;

    /** 全程耗时（毫秒） */
    private Long elapsedMs;

    /** 失败原因 */
    private String error;

    /** 协作式取消请求（cancel 端点置位；pipeline 在阶段边界检测后中止，PENDING 任务直接置 CANCELLED） */
    private Boolean cancelRequested;

    /** 异步任务入参（AsyncCreationTaskMessage 序列化，崩溃重启后重建管道入参用） */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object params;

    /** 创建于时间 */
    private Date createdAt;

    /** 更新于时间 */
    private Date updatedAt;

    /** 旧版章节 */
    public boolean legacyChapter() {
        return taskKind == null || taskKind == CreationTaskKind.LEGACY_CHAPTER;
    }
}
