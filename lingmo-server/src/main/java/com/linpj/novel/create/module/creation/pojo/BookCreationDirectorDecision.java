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

/** A2 导演决策账本：一拍一行，回合号在任务内唯一。 */
@TableName(value = "book_creation_director_decision", autoResultMap = true)
@Data
public class BookCreationDirectorDecision implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 运行ID */
    private Long runId;

    /** 轮次无 */
    private Integer roundNo;

    /** 执行任务ID */
    private Long executionTaskId;

    /** 动作ID */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID actionId;

    /** 动作 */
    private String action;

    /** 目标章节键 */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID targetChapterKey;

    /** 目标范围开始 */
    private Integer targetRangeStart;

    /** 目标范围结束 */
    private Integer targetRangeEnd;

    /** 候选修订号 */
    private Integer candidateRevision;

    /** 原因 */
    private String reason;

    /** 证据ID */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object evidenceIds;

    /** 载荷 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object payload;

    /** 输入指纹 */
    private String inputFingerprint;

    /** expected黑板修订号 */
    private Long expectedBlackboardRevision;

    /** 状态 */
    private String status;

    /** 子项任务ID */
    private Long childTaskId;

    /** 使用量输入令牌 */
    private Long usageInputTokens;

    /** 使用量输出令牌 */
    private Long usageOutputTokens;

    /** 使用量总数令牌 */
    private Long usageTotalTokens;

    /** 详情 */
    private String detail;

    /** 创建于时间 */
    private Date createdAt;

    /** 更新于时间 */
    private Date updatedAt;
}
