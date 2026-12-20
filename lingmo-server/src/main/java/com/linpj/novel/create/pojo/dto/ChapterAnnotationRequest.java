package com.linpj.novel.create.pojo.dto;

/**
 * 章节创作台作者标注请求。
 *
 * @param paragraph 段落序号（0 起，用于定位）
 * @param quote     选中的正文片段（可空）
 * @param note      作者批注（必填）
 */
public record ChapterAnnotationRequest(Integer paragraph, String quote, String note) {
}
