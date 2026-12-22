package com.linpj.novel.create.module.creation.pojo;

/** A4 规划变更提案裁定：期望版本 + 接受/拒绝 + 备注。 */
public record BookCreationProposalResolveRequest(long expectedVersion, boolean accept, String note) {}
