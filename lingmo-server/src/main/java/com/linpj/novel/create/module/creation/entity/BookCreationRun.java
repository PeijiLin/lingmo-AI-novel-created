package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

@TableName(value = "book_creation_run", autoResultMap = true)
@Data
public class BookCreationRun implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long bookId;

    private Long planId;

    private Long sourceRunId;

    private String executionMode;

    private String qualityMode;

    private Integer startOrdinal;

    private Integer endOrdinal;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object baseline;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object permissions;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object budget;

    private String status;

    private Long version;

    private String closeReason;

    private String idempotencyKey;

    private String commandFingerprint;

    private Date createdAt;

    private Date updatedAt;

    private Boolean trialEnabled;

    private Boolean trialConfirmed;

    private String waitingReason;

    private Long supersededByRunId;
}
