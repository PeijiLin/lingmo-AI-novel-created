package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import com.linpj.novel.create.common.utils.UuidTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

/** A4 规划变更提案：差异、理由、影响与作者裁定。 */
@TableName(value = "book_creation_plan_proposal", autoResultMap = true)
@Data
public class BookCreationPlanProposal implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID proposalId;

    private Long runId;

    private Long decisionId;

    private Long basePlanId;

    private Long basePlanVersion;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object diff;

    private String reason;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object impact;

    private String status;

    private Long version;

    private Long resolvedBy;

    private Date resolvedAt;

    private Long successorPlanId;

    private Long successorRunId;

    private Date createdAt;

    private Date updatedAt;
}
