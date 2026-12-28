package com.linpj.novel.create.module.creation.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/** 章节结算类 */
@TableName(value = "chapter_settlement", autoResultMap = true)
@Data
public class ChapterSettlement implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 章节ID */
    private Long chapterId;

    /** 内容修订号 */
    private Long contentRevision;

    /** 书籍ID */
    private Long bookId;

    /** 序号 */
    private Integer ordinal;

    /** 候选ID */
    private Long candidateId;

    /** 内容快照 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object contentSnapshot;

    /** 提取 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object extraction;

    /** 核心状态 */
    private String coreStatus;

    /** 核心失败 */
    private String coreFailure;

    /** RAG状态 */
    private String ragStatus;

    /** RAG尝试次数 */
    private Integer ragAttempts;

    /** RAG重试时间 */
    private Date ragRetryAt;

    /** Wiki状态 */
    private String wikiStatus;

    /** Wiki尝试次数 */
    private Integer wikiAttempts;

    /** Wiki重试时间 */
    private Date wikiRetryAt;

    /** 创建于时间 */
    private Date createdAt;

    /** 已采纳用户ID */
    private Long adoptedByUserId;
}
