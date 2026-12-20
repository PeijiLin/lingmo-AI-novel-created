package com.linpj.novel.create.pojo.dto;

/**
 * 章节创作台采用候选请求。
 *
 * @param expectedVersion 整书任务版本号（乐观锁）
 */
public record ChapterAdoptRequest(Long expectedVersion) {
}
