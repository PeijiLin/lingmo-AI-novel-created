package com.linpj.novel.create.module.creation.pojo;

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

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 请求ID */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID requestId;

    /** 运行ID */
    private Long runId;

    /** 决策ID */
    private Long decisionId;

    /** 来源角色 */
    private String originRole;

    /** 执行任务ID */
    private Long executionTaskId;

    /** 节点ID */
    private String nodeId;

    /** variant */
    private String variant;

    /** 尝试次数 */
    private Integer attempt;

    /** 快照ID */
    private Long snapshotId;

    /** suspended步骤无 */
    private Integer suspendedStepNo;

    /** 候选ID */
    private Long candidateId;

    /** 章节键 */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID chapterKey;

    /** 请求类型 */
    private String requestType;

    /** question */
    private String question;

    /** 输入指纹 */
    private String inputFingerprint;

    /** 状态 */
    private String status;

    /** 版本 */
    private Long version;

    /** 回复类型 */
    private String replyType;

    /** 回复文本 */
    private String replyText;

    /** replied */
    private Long repliedBy;

    /** replied时间 */
    private Date repliedAt;

    /** 已消费时间 */
    private Date consumedAt;

    /** 创建于时间 */
    private Date createdAt;

    /** 更新于时间 */
    private Date updatedAt;
}
