package com.linpj.novel.create.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;
import java.util.UUID;

/**
 * 章节创作台作者标注：锚定工作副本里的段落与引文，保存作者自己的批注。
 */
@TableName("book_chapter_studio_annotation")
@Data
public class BookChapterStudioAnnotation implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    private UUID chapterKey;

    private Integer paragraph;

    private String quote;

    private String note;

    private Long createdBy;

    private Date createdAt;
}
