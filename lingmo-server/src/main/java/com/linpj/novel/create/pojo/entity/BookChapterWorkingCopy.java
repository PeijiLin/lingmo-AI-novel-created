package com.linpj.novel.create.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

/**
 * 章节创作台工作副本：作者编辑落在本表，不覆盖不可变的 AI 候选稿。
 */
@TableName("book_chapter_working_copy")
@Data
public class BookChapterWorkingCopy implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    private UUID chapterKey;

    private Long baseCandidateId;

    private Long workingRevision;

    private String content;

    private Integer wordCount;

    private String reviewStatus;

    private Long reviewedRevision;

    /** 最近一次针对该工作版本的 Critic 报告（JSON 文本，库内 jsonb）。 */
    private String reviewReport;

    private Date reviewedAt;

    private Long updatedBy;

    private Date createdAt;

    private Date updatedAt;
}
