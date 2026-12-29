package com.linpj.novel.create.module.book.service;

/**
 * 章节草稿修改前置守卫 SPI：由整书创作模块按条件实现，
 * 避免 module.book 直接依赖 module.creation（与 WorkbenchRunSummaryProvider 同向）。
 */
public interface BookDraftGuard {

    /**
     * 判断草稿当前是否被活跃整书任务的续写基线/候选快照冻结引用。
     *
     * @return 被冻结时的中文阻止原因；可安全修改时返回 null
     */
    String blockReason(long bookId, long draftId);
}
