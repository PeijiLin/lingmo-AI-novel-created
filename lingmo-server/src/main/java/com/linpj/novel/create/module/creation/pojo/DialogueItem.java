package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;

/**
 * 对话时间线条目：按 kind 区分三种载荷。
 *
 * <p>MESSAGE 使用 sender/content；AUTHOR_REQUEST 使用 request；PLAN_PROPOSAL 使用 proposal。
 */
public record DialogueItem(String kind, String id, Instant createdAt, String sender, String content,
                           BookCreationAuthorRequestVo request, BookCreationPlanProposalVo proposal) {}
