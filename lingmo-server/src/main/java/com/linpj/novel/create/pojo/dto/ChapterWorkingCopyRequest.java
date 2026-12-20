package com.linpj.novel.create.pojo.dto;

/**
 * 章节创作台工作副本保存请求。
 *
 * @param expectedRevision 客户端持有的工作副本版本号；0 表示尚未创建副本
 * @param content          纯文本正文（段落以换行分隔）
 */
public record ChapterWorkingCopyRequest(Long expectedRevision, String content) {
}
