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

/** A2 导演决策账本：一拍一行，回合号在任务内唯一。 */
@TableName(value = "book_creation_director_decision", autoResultMap = true)
@Data
public class BookCreationDirectorDecision implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    private Integer roundNo;

    private Long executionTaskId;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID actionId;

    private String action;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID targetChapterKey;

    private Integer targetRangeStart;

    private Integer targetRangeEnd;

    private Integer candidateRevision;

    private String reason;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object evidenceIds;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object payload;

    private String inputFingerprint;

    private Long expectedBlackboardRevision;

    private String status;

    private Long childTaskId;

    private Long usageInputTokens;

    private Long usageOutputTokens;

    private Long usageTotalTokens;

    private String detail;

    private Date createdAt;

    private Date updatedAt;
}
