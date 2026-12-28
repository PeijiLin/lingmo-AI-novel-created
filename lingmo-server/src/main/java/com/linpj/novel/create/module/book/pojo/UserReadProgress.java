package com.linpj.novel.create.module.book.pojo;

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

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户ID */
    private Long userId;

    /** 书籍ID */
    private Long bookId;

    /** 章节ID */
    private Long chapterId;

    /** 滚动Y */
    private Long scrollY;

    /** 已结束时间 */
    private Date finishedAt;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

    /** 序列化版本号 */
    @TableField(exist = false)
    private static final long serialVersionUID = 1L;
}
