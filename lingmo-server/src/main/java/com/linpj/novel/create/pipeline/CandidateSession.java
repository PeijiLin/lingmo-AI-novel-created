package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.bookcreation.BookCreationSnapshot;

/**
 * 候选链路会话（Task 8 自 CreationPipelineService 内部类提升为包级顶层）：
 * 一次候选生成持有的快照 + 账本 journal + 规则阻塞标记。
 * journal/blocked 的读写口径不变（blocked 由候选评审在规则阻塞时置位）。
 */
final class CandidateSession {

    final BookCreationSnapshot snapshot;
    final CreationPipelineService.CandidateJournal journal;
    boolean blocked;

    CandidateSession(BookCreationSnapshot snapshot, CreationPipelineService.CandidateJournal journal) {
        this.snapshot = snapshot;
        this.journal = journal;
    }
}
