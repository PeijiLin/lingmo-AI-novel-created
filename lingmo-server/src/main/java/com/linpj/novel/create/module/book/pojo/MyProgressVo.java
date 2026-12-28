package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 「我的继续阅读」条目（T4）：进度行 + 书籍/章节展示字段一次性回填，
 * 供书架页合并云端与本地进度、个人页统一在读计数；时间均为 epoch 毫秒。
 */
@Data
public class MyProgressVo implements Serializable {
    /** 书籍ID */
    private Long bookId;
    /** 书籍名称 */
    private String bookName;
    /** picURL */
    private String picUrl;
    /** 作者名称 */
    private String authorName;
    /** 章节ID */
    private Long chapterId;
    /** 章节名称 */
    private String chapterName;
    /** 章节数量 */
    private Integer chapterNum;
    /** 已结束 */
    private Long finishedAt;
    /** 更新于 */
    private Long updatedAt;
}
