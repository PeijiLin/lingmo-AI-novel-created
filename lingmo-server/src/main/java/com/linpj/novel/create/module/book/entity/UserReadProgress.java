package com.linpj.novel.create.module.book.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 用户阅读进度（C4 上云）：每用户每本书一行，保存当前章节与章内滚动位置；
 * finishedAt 非空表示已读完（只进不退）。
 *
 * @TableName user_read_progress
 */
@TableName(value = "user_read_progress")
@Data
public class UserReadProgress implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long bookId;

    private Long chapterId;

    private Long scrollY;

    private Date finishedAt;

    private Date createTime;

    private Date updateTime;

    @TableField(exist = false)
    private static final long serialVersionUID = 1L;
}
