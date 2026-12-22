package com.linpj.novel.create.module.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * Wiki 关系边（页卡级， CURRENT / ACTIVE 两种状态；图谱只读视图的权威来源）
 *
 * @author HL
 */
@TableName("novel_wiki_edge")
@Data
public class NovelWikiEdge implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long bookId;

    private Long fromPageId;

    private Long toPageId;

    /** MENTOR / FAMILY / ALLY / ENEMY / SUBORDINATE / ROMANCE / OTHER */
    private String relationType;

    private String description;

    private Long sourceChapterId;

    private Integer chapterNum;

    private Double confidence;

    private String status;

    private Date createdAt;

    private Date updatedAt;
}
