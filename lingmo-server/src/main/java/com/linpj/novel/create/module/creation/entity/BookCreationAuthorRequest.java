package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.UuidTypeHandler;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

/** A4 作者卡点账本：普通问询 / 重写授权，答复与消费幂等持久化。 */
@TableName(value = "book_creation_author_request", autoResultMap = true)
@Data
public class BookCreationAuthorRequest implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID requestId;

    private Long runId;

    private Long decisionId;

    private String originRole;

    private Long executionTaskId;

    private String nodeId;

    private String variant;

    private Integer attempt;

    private Long snapshotId;

    private Integer suspendedStepNo;

    private Long candidateId;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID chapterKey;

    private String requestType;

    private String question;

    private String inputFingerprint;

    private String status;

    private Long version;

    private String replyType;

    private String replyText;

    private Long repliedBy;

    private Date repliedAt;

    private Date consumedAt;

    private Date createdAt;

    private Date updatedAt;
}
