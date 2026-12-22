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

@TableName(value = "book_creation_context_snapshot", autoResultMap = true)
@Data
public class BookCreationContextSnapshot implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID chapterKey;

    private Integer cardRevision;

    private String fingerprint;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object snapshot;

    private Date createdAt;
}
