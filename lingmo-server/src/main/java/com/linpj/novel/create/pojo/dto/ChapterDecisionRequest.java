package com.linpj.novel.create.pojo.dto;

/** 章节创作台连续性裁定：issueId 形如 continuity:&lt;checkId&gt;，plan 为 A/B/C。 */
public record ChapterDecisionRequest(long expectedRevision, String issueId, String plan) {
}
