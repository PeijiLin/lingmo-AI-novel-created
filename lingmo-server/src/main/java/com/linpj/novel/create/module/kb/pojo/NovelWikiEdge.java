package com.linpj.novel.create.module.kb.pojo;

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

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 书籍ID */
    private Long bookId;

    /** 页面ID */
    private Long fromPageId;

    /** 页面ID */
    private Long toPageId;

    /** MENTOR / FAMILY / ALLY / ENEMY / SUBORDINATE / ROMANCE / OTHER */
    private String relationType;

    /** 描述 */
    private String description;

    /** 来源章节ID */
    private Long sourceChapterId;

    /** 章节数量 */
    private Integer chapterNum;

    /** 置信度 */
    private Double confidence;

    /** 状态 */
    private String status;

    /** 创建于时间 */
    private Date createdAt;

    /** 更新于时间 */
    private Date updatedAt;
}
