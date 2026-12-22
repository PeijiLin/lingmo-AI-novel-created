package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import com.linpj.novel.create.common.utils.UuidTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.UUID;

@TableName(value = "book_creation_plan_chapter", autoResultMap = true)
@Data
public class BookCreationPlanChapter implements Serializable {

    private Long planId;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID chapterKey;

    private Integer ordinal;

    private Integer targetWords;

    private Long boundDraftId;

    private Long boundContentRevision;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object card;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID volumeKey;
}
