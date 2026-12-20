package com.linpj.novel.create.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

/**
 * 章节创作台裁定记录：作者对连续性冲突选择的 A/B/C 方案。
 */
@TableName("book_chapter_studio_decision")
@Data
public class BookChapterStudioDecision implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    private UUID chapterKey;

    private String issueId;

    private String plan;

    private String note;

    private Boolean contentApplied;

    private Long createdBy;

    private Date createdAt;
}
