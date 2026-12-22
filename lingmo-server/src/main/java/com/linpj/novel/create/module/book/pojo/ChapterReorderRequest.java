package com.linpj.novel.create.module.book.pojo;

import java.util.List;

/**
 * 章节重排请求（A4）：chapterIds 为该书全部章节草稿 id 的期望顺序排列，
 * 必须恰好覆盖全书章节集合（不多不少、不重复）。
 *
 * @author HL
 */
public record ChapterReorderRequest(Long bookId, List<Long> chapterIds) {
}
