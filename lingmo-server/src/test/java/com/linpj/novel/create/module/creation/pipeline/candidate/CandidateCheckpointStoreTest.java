package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 候选检查点恢复簇（Task 8 自 CreationPipelineService 拆出）：写作恢复须过空文本与
 * 指纹双检、审查恢复须过输入指纹、损坏的检查点一律降级为未命中（null）而非抛出；
 * 节点成功落账在服务缺位/故障时静默（旁路能力绝不阻断管道）。
 */
class CandidateCheckpointStoreTest {

    private final CandidateCheckpointStore store = new CandidateCheckpointStore(null);

    @Test
    void recoverWritingReturnsTextWhenFingerprintMatches() {
        String text = "第一章正文内容";
        var journal = mock(CreationPipelineService.CandidateJournal.class);
        when(journal.recover(StageCode.WRITING, 1, "hash-1"))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(
                        JsonUtil.toJson(Map.of("text", text)), CandidateCheckpointStore.textHash(text)));

        assertEquals(text, store.recoverWriting(journal, 1, "hash-1"));
    }

    @Test
    void recoverWritingRejectsFingerprintMismatchAndCorruption() {
        var journal = mock(CreationPipelineService.CandidateJournal.class);
        when(journal.recover(any(), eq(1), any())).thenReturn(
                new CreationPipelineService.CandidateCheckpoint(JsonUtil.toJson(Map.of("text", "正文")), "other-hash"));
        assertNull(store.recoverWriting(journal, 1, "hash-1"));

        when(journal.recover(any(), eq(2), any())).thenReturn(
                new CreationPipelineService.CandidateCheckpoint("{broken-json", "h"));
        assertNull(store.recoverWriting(journal, 2, "hash-1"));

        when(journal.recover(any(), eq(3), any())).thenReturn(null);
        assertNull(store.recoverWriting(journal, 3, "hash-1"));
    }

    @Test
    void recoverPartialWritingReturnsTextWhenValid() {
        String text = "正文。".repeat(90); // 270 字 ≥ 200
        var journal = mock(CreationPipelineService.CandidateJournal.class);
        when(journal.recover(StageCode.WRITING, CandidateCheckpointStore.PARTIAL_DRAFT_ROUND, "h1"))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(
                        JsonUtil.toJson(Map.of("text", text, "partial", true)),
                        CandidateCheckpointStore.textHash(text)));

        assertEquals(text, store.recoverPartialWriting(journal, "h1", 200));
    }

    @Test
    void recoverPartialWritingRejectsShortNotPartialAndMismatch() {
        String shortText = "短断点。".repeat(10); // 40 字 < 200
        var journal = mock(CreationPipelineService.CandidateJournal.class);
        when(journal.recover(any(), eq(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND), any()))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(
                        JsonUtil.toJson(Map.of("text", shortText, "partial", true)),
                        CandidateCheckpointStore.textHash(shortText)));
        assertNull(store.recoverPartialWriting(journal, "h1", 200), "短断点不得跨代续上");

        String longText = "正文。".repeat(90);
        when(journal.recover(any(), eq(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND), any()))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(
                        JsonUtil.toJson(Map.of("text", longText)),
                        CandidateCheckpointStore.textHash(longText)));
        assertNull(store.recoverPartialWriting(journal, "h1", 200), "未标记 partial 的整稿不得当断点");

        when(journal.recover(any(), eq(CandidateCheckpointStore.PARTIAL_DRAFT_ROUND), any()))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(
                        JsonUtil.toJson(Map.of("text", longText, "partial", true)), "wrong-hash"));
        assertNull(store.recoverPartialWriting(journal, "h1", 200), "指纹不一致不得恢复");
    }

    @Test
    void saveCandidateWritingDelegatesToJournal() {
        var journal = mock(CreationPipelineService.CandidateJournal.class);

        store.saveCandidateWriting(journal, 2, new WriterAgent.WriteResult("候选正文", 321L), "hash-9");

        verify(journal).write(StageCode.WRITING, 2, Map.of("text", "候选正文"), 321L, "候选正文", "hash-9");
    }

    @Test
    void restoreReviewRequiresMatchingInputHashAndScoredReport() {
        ReviewReport report = new ReviewReport();
        report.setOverallScore(8);
        var journal = mock(CreationPipelineService.CandidateJournal.class);
        var saved = journal.recover(StageCode.CRITIC, 1, "hash-2");
        assertNull(saved); // 仅占位说明：本例直接构造检查点
        var checkpoint = new CreationPipelineService.CandidateCheckpoint(JsonUtil.toJson(report), "hash-2");

        assertNotNull(store.restoreReview(checkpoint, "hash-2"));
        assertNull(store.restoreReview(checkpoint, "hash-其他"));
        assertNull(store.restoreReview(null, "hash-2"));
    }

    @Test
    void requireCandidateReviewBudgetRejectsAtL3() {
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getChapter().setMaxTokens(100);
        props.getChapter().setMaxElapsedMs(0);
        StageUsage usage = new StageUsage();
        usage.addTokens(100); // 100% → L3
        ChapterBudget budget = new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());

        assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> CandidateCheckpointStore.requireCandidateReviewBudget(budget));
        // null 预算（无守卫会话）不拒绝——与拆分前语义一致
        CandidateCheckpointStore.requireCandidateReviewBudget(null);
    }

    @Test
    void markNodeSucceededClampsTokensAndSwallowsFailures() {
        NodeCheckpointService checkpointService = mock(NodeCheckpointService.class);
        CandidateCheckpointStore withService = new CandidateCheckpointStore(checkpointService);

        withService.markNodeSucceeded(9L, "NODE", "h", -5, null);
        verify(checkpointService).markSucceeded(9L, "NODE", "h", 0, null);

        doThrow(new RuntimeException("db down")).when(checkpointService)
                .markSucceeded(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        // 服务故障静默：不得抛出阻断管道
        withService.markNodeSucceeded(9L, "NODE", "h", 10, null);
        // 服务缺位同样静默
        store.markNodeSucceeded(9L, "NODE", "h", 10, null);
    }

    @Test
    void sha256OfIsDeterministicHexDigest() {
        String first = CandidateCheckpointStore.sha256Of("内容一");
        assertEquals(first, CandidateCheckpointStore.sha256Of("内容一"));
        assertEquals(64, first.length());
        org.junit.jupiter.api.Assertions.assertNotEquals(first, CandidateCheckpointStore.sha256Of("内容二"));
    }

    @Test
    void planningInputHashChangesWithAnyInputField() {
        var base = new com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest();
        base.setBookId(7L);
        base.setChapterId(11L);
        base.setUserInput("续写");
        base.setCreationType("续写");
        String hash = CandidateCheckpointStore.planningInputHash(base);
        assertEquals(hash, CandidateCheckpointStore.planningInputHash(base));

        var changed = new com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest();
        changed.setBookId(7L);
        changed.setChapterId(11L);
        changed.setUserInput("改写");
        changed.setCreationType("续写");
        org.junit.jupiter.api.Assertions.assertNotEquals(hash, CandidateCheckpointStore.planningInputHash(changed));
    }
}
