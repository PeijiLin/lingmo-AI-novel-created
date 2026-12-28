package com.linpj.novel.create.module.creation.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/** 书籍创建运行类 */
@TableName(value = "book_creation_run", autoResultMap = true)
@Data
public class BookCreationRun implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 书籍ID */
    private Long bookId;

    /** 计划ID */
    private Long planId;

    /** 来源运行ID */
    private Long sourceRunId;

    /** 执行模式 */
    private String executionMode;

    /** quality模式 */
    private String qualityMode;

    /** 开始序号 */
    private Integer startOrdinal;

    /** 结束序号 */
    private Integer endOrdinal;

    /** 基线 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object baseline;

    /** 权限 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object permissions;

    /** 预算 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object budget;

    /** 状态 */
    private String status;

    /** 版本 */
    private Long version;

    /** 关闭原因 */
    private String closeReason;

    /** idempotency键 */
    private String idempotencyKey;

    /** 命令指纹 */
    private String commandFingerprint;

    /** 创建于时间 */
    private Date createdAt;

    /** 更新于时间 */
    private Date updatedAt;

    /** 是否尝试启用 */
    private Boolean trialEnabled;

    /** 是否尝试已确认 */
    private Boolean trialConfirmed;

    /** 等待中原因 */
    private String waitingReason;

    /** superseded运行ID */
    private Long supersededByRunId;
}
