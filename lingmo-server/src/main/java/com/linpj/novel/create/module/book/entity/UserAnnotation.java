package com.linpj.novel.create.module.book.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 用户批注（C4 上云）：clientId 为本地生成的 uuid，(userId, clientId) 唯一，重复同步幂等更新。
 *
 * @TableName user_annotation
 */
@TableName(value = "user_annotation")
@Data
public class UserAnnotation implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 客户端生成的批注 uuid（本地 localStorage 中的 id） */
    private String clientId;

    private Long bookId;

    private Long chapterId;

    /** 被标注的原文片段 */
    private String quote;

    private String note;

    private Date createTime;

    private Date updateTime;

    @TableField(exist = false)
    private static final long serialVersionUID = 1L;
}
