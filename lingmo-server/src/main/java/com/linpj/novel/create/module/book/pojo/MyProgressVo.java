package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 「我的继续阅读」条目（T4）：进度行 + 书籍/章节展示字段一次性回填，
 * 供书架页合并云端与本地进度、个人页统一在读计数；时间均为 epoch 毫秒。
 */
@Data
public class MyProgressVo implements Serializable {
    private Long bookId;
    private String bookName;
    private String picUrl;
    private String authorName;
    private Long chapterId;
    private String chapterName;
    private Integer chapterNum;
    private Long finishedAt;
    private Long updatedAt;
}
