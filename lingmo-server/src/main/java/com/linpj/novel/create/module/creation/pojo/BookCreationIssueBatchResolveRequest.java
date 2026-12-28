package com.linpj.novel.create.module.creation.pojo;

import java.util.List;
import java.util.UUID;

/**
 * 批量语义误报裁定：一次请求对多个候选版本的多个问题做裁定。
 *
 * <p>每项绑定章节、问题 ID、候选 ID/版本与理由；任一项绑定过期则整批拒绝，
 * 不产生部分写入。裁定只对指定候选版本生效。
 */
public record BookCreationIssueBatchResolveRequest(long expectedVersion, List<Item> items) {

    /** 项目记录类 */
    public record Item(UUID chapterKey, String issueId, long candidateId, int candidateRevision, String reason) {}
}
