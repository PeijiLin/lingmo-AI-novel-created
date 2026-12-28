package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 候选链路会话（Task 8 自 CreationPipelineService 内部类提升为包级顶层）：
 * 一次候选生成持有的快照 + 账本 journal + 规则阻塞标记。
 * journal/blocked 的读写口径不变（blocked 由候选评审在规则阻塞时置位）。
 */
public final class CandidateSession {

    /** 快照 */
    public final BookCreationSnapshot snapshot;
    /** 候选Journal类 */
    public final CreationPipelineService.CandidateJournal journal;
    /** 本次候选生成的模型引用（组装每个 Agent 上下文时盖上）；null = 平台默认 */
    public final ModelRef modelRef;
    /** 是否blocked */
    public boolean blocked;

    public CandidateSession(BookCreationSnapshot snapshot, CreationPipelineService.CandidateJournal journal) {
        this(snapshot, journal, null);
    }

    public CandidateSession(BookCreationSnapshot snapshot, CreationPipelineService.CandidateJournal journal,
                            ModelRef modelRef) {
        this.snapshot = snapshot;
        this.journal = journal;
        this.modelRef = modelRef;
    }
}
