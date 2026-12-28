package com.linpj.novel.create.module.book.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 书籍评论（C2）：整书评论可带 1-5 星评分（score），章节评论不评分（chapterId 非空时 score 必为 null，
 * 由部分唯一索引保证每用户每书至多一份评分）。
 *
 * @TableName book_comment
 */
@TableName(value = "book_comment")
@Data
public class BookComment implements Serializable {

    /** ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户ID */
    private Long userId;

    /** 书籍ID */
    private Long bookId;

    /** 章节评论的目标发布章节 id；整书评论为 null */
    private Long chapterId;

    /** 内容 */
    private String content;

    /** 评分 1-5（仅整书评论），null 表示不评分 */
    private Integer score;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

    /** 序列化版本号 */
    @TableField(exist = false)
    private static final long serialVersionUID = 1L;
}
