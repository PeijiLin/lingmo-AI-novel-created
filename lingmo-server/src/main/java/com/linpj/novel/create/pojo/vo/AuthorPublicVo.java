package com.linpj.novel.create.pojo.vo;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 作者公开主页（C3）：笔名/创作方向 + 已发布作品列表（无可读章节的草稿书不出现）。
 *
 * @author HL
 */
@Data
public class AuthorPublicVo implements Serializable {
    private Long authorId;
    private String penName;
    private String workDirection;
    private List<BookInfoListVo> books;
}
