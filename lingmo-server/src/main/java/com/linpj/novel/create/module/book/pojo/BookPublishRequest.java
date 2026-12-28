package com.linpj.novel.create.module.book.pojo;

import java.util.List;

/** chapters 缺省兼容旧客户端；显式发布必须提供非空章节版本列表。 */
public record BookPublishRequest(Long bookId, List<ChapterVersion> chapters) {
    /** 章节版本记录类 */
    public record ChapterVersion(Long chapterId, Long contentRevision) {
    }
}
