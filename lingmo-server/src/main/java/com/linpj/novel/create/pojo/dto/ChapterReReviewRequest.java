package com.linpj.novel.create.pojo.dto;

/**
 * 章节创作台重新审校请求。
 *
 * @param expectedRevision 客户端持有的工作副本版本号；审校只针对该版本正文
 */
public record ChapterReReviewRequest(Long expectedRevision) {
}
