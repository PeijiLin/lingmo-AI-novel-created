package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 评论展示对象（C2）：authorName 为评论者昵称（缺省回退账号名），mine 标记是否为当前登录用户所发。
 *
 * @author HL
 */
@Data
public class BookCommentVo implements Serializable {
    /** ID */
    private Long id;
    /** 用户ID */
    private Long userId;
    /** 作者名称 */
    private String authorName;
    /** 书籍ID */
    private Long bookId;
    /** 章节ID */
    private Long chapterId;
    /** 内容 */
    private String content;
    /** 评分 */
    private Integer score;
    /** 创建时间 */
    private Date createTime;
    /** 是否mine */
    private Boolean mine;
}
