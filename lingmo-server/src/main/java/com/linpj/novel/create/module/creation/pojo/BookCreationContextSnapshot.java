package com.linpj.novel.create.module.creation.pojo;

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

/** 书籍创建上下文快照类 */
@TableName(value = "book_creation_context_snapshot", autoResultMap = true)
@Data
public class BookCreationContextSnapshot implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 运行ID */
    private Long runId;

    /** 章节键 */
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID chapterKey;

    /** 卡片修订号 */
    private Integer cardRevision;

    /** 指纹 */
    private String fingerprint;

    /** 快照 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object snapshot;

    /** 创建于时间 */
    private Date createdAt;
}
