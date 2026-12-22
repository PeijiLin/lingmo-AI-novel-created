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
    private Long id;
    private Long userId;
    private String authorName;
    private Long bookId;
    private Long chapterId;
    private String content;
    private Integer score;
    private Date createTime;
    private Boolean mine;
}
