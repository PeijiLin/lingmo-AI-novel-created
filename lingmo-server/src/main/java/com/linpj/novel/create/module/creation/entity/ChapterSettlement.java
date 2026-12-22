package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

@TableName(value = "chapter_settlement", autoResultMap = true)
@Data
public class ChapterSettlement implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long chapterId;

    private Long contentRevision;

    private Long bookId;

    private Integer ordinal;

    private Long candidateId;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object contentSnapshot;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object extraction;

    private String coreStatus;

    private String coreFailure;

    private String ragStatus;

    private Integer ragAttempts;

    private Date ragRetryAt;

    private String wikiStatus;

    private Integer wikiAttempts;

    private Date wikiRetryAt;

    private Date createdAt;

    private Long adoptedByUserId;
}
