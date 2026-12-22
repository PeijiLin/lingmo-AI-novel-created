package com.linpj.novel.create.module.creation.pojo;

/** 语义误报裁定：绑定任务期望版本、候选版本与理由（裁定只对指定候选版本生效）。 */
public record BookCreationIssueResolveRequest(long expectedVersion, long candidateId, int candidateRevision, String reason) {}
