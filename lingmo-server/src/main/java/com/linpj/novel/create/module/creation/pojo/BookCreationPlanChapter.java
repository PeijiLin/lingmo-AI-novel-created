package com.linpj.novel.create.module.creation.pojo;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import com.linpj.novel.create.common.utils.UuidTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.UUID;

/** 书籍创建计划章节类 */
@TableName(value = "book_creation_plan_chapter", autoResultMap = true)
@Data
public class BookCreationPlanChapter implements Serializable {

    /** 计划ID */
    private Long planId;

    /** 章节键 */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID chapterKey;

    /** 序号 */
    private Integer ordinal;

    /** 目标词语 */
    private Integer targetWords;

    /** bound草稿ID */
    private Long boundDraftId;

    /** bound内容修订号 */
    private Long boundContentRevision;

    /** 卡片 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object card;

    /** 卷键 */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID volumeKey;
}
