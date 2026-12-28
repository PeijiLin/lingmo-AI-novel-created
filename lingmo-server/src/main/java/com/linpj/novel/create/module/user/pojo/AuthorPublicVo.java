package com.linpj.novel.create.module.user.pojo;

import lombok.Data;

import java.io.Serializable;
import java.util.List;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;

/**
 * 作者公开主页（C3）：笔名/创作方向 + 已发布作品列表（无可读章节的草稿书不出现）。
 *
 * @author HL
 */
@Data
public class AuthorPublicVo implements Serializable {
    /** 作者ID */
    private Long authorId;
    /** 作者本人用户 ID（前端据此判断「是不是自己」以隐藏关注按钮） */
    private Long userId;
    /** pen名称 */
    private String penName;
    /** workDirection */
    private String workDirection;
    /** 已发布作品总字数（T11 统计条） */
    private Long totalWordCount;
    /** 已发布作品总阅读量（T11 统计条） */
    private Long totalVisits;
    /** 粉丝数（T11） */
    private Long followerCount;
    /** 书籍列表 */
    private List<BookInfoListVo> books;
}
