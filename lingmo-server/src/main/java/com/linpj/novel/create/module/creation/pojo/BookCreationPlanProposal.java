package com.linpj.novel.create.module.creation.pojo;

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

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 提议ID */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID proposalId;

    /** 运行ID */
    private Long runId;

    /** 决策ID */
    private Long decisionId;

    /** 基础计划ID */
    private Long basePlanId;

    /** 基础计划版本 */
    private Long basePlanVersion;

    /** 差异 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object diff;

    /** 原因 */
    private String reason;

    /** 影响 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object impact;

    /** 状态 */
    private String status;

    /** 版本 */
    private Long version;

    /** 已解决 */
    private Long resolvedBy;

    /** 已解决时间 */
    private Date resolvedAt;

    /** successor计划ID */
    private Long successorPlanId;

    /** successor运行ID */
    private Long successorRunId;

    /** 创建于时间 */
    private Date createdAt;

    /** 更新于时间 */
    private Date updatedAt;
}
