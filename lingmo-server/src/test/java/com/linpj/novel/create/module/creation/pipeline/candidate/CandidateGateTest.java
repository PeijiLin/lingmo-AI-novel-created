package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.pipeline.model.AgentEvent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 候选安全关口簇（Task 8 自 CreationPipelineService 拆出）：无命中直通落 PASS；
 * 命中优先恢复检查点修复稿（免重复生成且不重复落账）、未命中经安全修复改写；
 * 修复后仍命中转人审拒绝；扫描故障包装为 CandidateRejected。
 */
class CandidateGateTest {

    private static final int POST_GATE_ROUND = 95;
    private static final String DRAFT = "含命中词的原稿正文";
    private static final SensitiveTerms.Hit HIT = new SensitiveTerms.Hit("命中词", "TEST", 2);

    private final FinalDraftGate finalDraftGate = mock(FinalDraftGate.class);
    private final WriterAgent writerAgent = mock(WriterAgent.class);
    private final BookCreationSnapshot snapshot = mock(BookCreationSnapshot.class);
    private final ChapterOutline outline = new ChapterOutline();
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);

    private CandidateGate gate() {
        return gate(false);
    }

    /** 带断点续写开关的 Gate（默认关 = 存量用例行为） */
    private CandidateGate gate(boolean partialResume) {
        return new CandidateGate(finalDraftGate, new CandidateCheckpointStore(null),
                new WriterRetryExecutor(writerAgent, null), POST_GATE_ROUND, writerAgent, partialResume);
    }

    private CandidateSession sessionWith(StubJournal journal) {
        when(snapshot.bookId()).thenReturn(7L);
        when(snapshot.writer(any())).thenReturn(mock(WriterContext.class));
        return new CandidateSession(snapshot, journal);
    }

    @Test
    void cleanDraftPassesThroughWithPassRecord() {
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of());
        StageUsage usage = new StageUsage();

        var gated = gate().gateCandidate(DRAFT, outline, sessionWith(new StubJournal()), emitter, usage, null, 42L);

        assertEquals(DRAFT, gated.text());
        assertFalse(gated.repaired());
        assertEquals(SafetyDisposition.PASSED, gated.safetyDisposition());
        assertEquals(0, usage.getStages());
        verify(finalDraftGate).recordPass(7L, null, DRAFT.length());
    }

    @Test
    void restoredRepairSkipsGenerationAndJournalWrite() {
        String repairedText = "修复后的干净正文";
        StubJournal journal = new StubJournal();
        journal.recoverResult = new CreationPipelineService.CandidateCheckpoint(
                JsonUtil.toJson(Map.of("text", repairedText)),
                CandidateCheckpointStore.textHash(repairedText));
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of(HIT));
        when(finalDraftGate.scan(repairedText)).thenReturn(List.of());
        StageUsage usage = new StageUsage();

        var gated = gate().gateCandidate(DRAFT, outline, sessionWith(journal), emitter, usage, null, 42L);

        assertEquals(repairedText, gated.text());
        assertTrue(gated.repaired());
        assertEquals(SafetyDisposition.REPAIRED, gated.safetyDisposition());
        verify(writerAgent, never()).rewrite(any(), any(), any(), any(Integer.class), any());
        assertTrue(journal.writes.stream().noneMatch(w -> w.round() == POST_GATE_ROUND),
                "恢复稿不重复落账（恢复语义与拆分前一致）");
    }

    @Test
    void freshRepairGeneratesCleansAndRecordsRewrite() {
        StubJournal journal = new StubJournal();
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of(HIT));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any()))
                .then(inv -> new WriterAgent.WriteResult("修复<!--内部>-->后正文", 33L));
        when(finalDraftGate.scan("修复后正文")).thenReturn(List.of());
        StageUsage usage = new StageUsage();

        var gated = gate().gateCandidate(DRAFT, outline, sessionWith(journal), emitter, usage, null, 42L);

        assertEquals("修复后正文", gated.text());
        assertEquals(33, usage.getTotalTokens());
        assertEquals(1, usage.getStages());
        verify(finalDraftGate).recordRewrite(7L, null, List.of(HIT), DRAFT.length());
        assertTrue(journal.writes.stream().anyMatch(w -> w.round() == POST_GATE_ROUND
                && String.valueOf(w.artifact()).contains(FinalDraftGate.ACTION_REWRITE)));
    }

    @Test
    void remainingHitsAfterRepairRejectToManualReview() {
        StubJournal journal = new StubJournal();
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of(HIT));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any()))
                .thenReturn(new WriterAgent.WriteResult("仍含命中词的修复稿", 5L));
        when(finalDraftGate.scan("仍含命中词的修复稿")).thenReturn(List.of(HIT));

        var e = assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> gate().gateCandidate(DRAFT, outline, sessionWith(journal), emitter, new StageUsage(), null, 42L));
        assertEquals("候选终稿需要安全人审", e.getMessage());
        verify(finalDraftGate).recordManualReview(eq(7L), eq(null), eq(List.of(HIT)), any(Integer.class));
    }

    @Test
    void scanFailureWrappedAsCandidateRejected() {
        when(finalDraftGate.scan(any())).thenThrow(new RuntimeException("wordlist down"));

        var e = assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> gate().gateCandidate(DRAFT, outline, sessionWith(new StubJournal()), emitter, new StageUsage(), null, 42L));
        assertEquals("候选安全校验无法完成", e.getMessage());
    }

    @Test
    void writeCandidateRejectsEmptyAfterCleaning() {
        StubJournal journal = new StubJournal();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("<!--仅标记-->", 5L));

        var e = assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> gate().writeCandidate(mock(WriterContext.class), emitter, null, null,
                        sessionWith(journal), 1, "hash-1"));
        assertEquals("未生成有效候选正文", e.getMessage());
        assertTrue(journal.writes.stream().anyMatch(w -> w.round() == CandidateGate.EMPTY_CANDIDATE_ROUND));
    }

    @Test
    void resumeCandidateWritingContinuesViaJournalAndMarksPartial() {
        StubJournal journal = new StubJournal();
        String partial = "正文。".repeat(90);
        when(writerAgent.continueDraft(any(), eq(partial), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult(partial + "续写段", 9L));

        var result = gate(true).resumeCandidateWriting(mock(WriterContext.class), emitter, partial, "h1",
                sessionWith(journal), 1);

        assertEquals(partial + "续写段", result.text());
        // 续写经 journal.model(node + ":CONT") 计费（账本桩记录节点名）
        assertTrue(journal.modelNodes.stream().anyMatch(n -> n.endsWith(":CONT")), journal.modelNodes.toString());
        // 合并稿以 resume=partial 落账（供事后抽检续写稿质量）
        assertTrue(journal.writes.stream().anyMatch(w -> w.round() == 1
                && Map.of("text", partial + "续写段", "resume", "partial").equals(w.artifact())
                && "h1".equals(w.hash())), journal.writes.toString());
    }

    @Test
    void writeCandidateKeepsCitationsAndEmitsCitationCheck() {
        var context = mock(WriterContext.class);
        when(context.getWorldSetting()).thenReturn("- [wiki:12] 青云宗");
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult(
                "他走进青云宗[wiki:12]，又绕到[wiki:99]的后山。", 5L));

        var result = gate().writeCandidate(context, emitter, null, null,
                sessionWith(new StubJournal()), 1, "h1");

        assertTrue(result.text().contains("[wiki:12]"), "存储文本保留引文标记供展示层解析");
        ArgumentCaptor<AgentEvent> captor = ArgumentCaptor.forClass(AgentEvent.class);
        verify(emitter).emitAgent(captor.capture());
        assertEquals("CITATION_CHECK", captor.getValue().getKind());
        assertEquals(false, captor.getValue().getOk(), "99 不在上下文中应判失败");
    }

    @Test
    void writeCandidateWithResumeEnabledPersistsPartialAtRound1() {
        StubJournal journal = new StubJournal();
        String partial = "正文。".repeat(90);
        when(writerAgent.write(any(), any(), any(com.linpj.novel.create.module.creation.agent.WriteCapture.class)))
                .thenAnswer(inv -> {
                    com.linpj.novel.create.module.creation.agent.WriteCapture capture = inv.getArgument(2);
                    capture.append(partial);
                    throw new RuntimeException("stream broke");
                });
        when(writerAgent.continueDraft(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenAnswer(inv -> new WriterAgent.WriteResult(inv.getArgument(1) + "续写段", 9L));

        var result = gate(true).writeCandidate(mock(WriterContext.class), emitter, null, null,
                sessionWith(journal), 1, "h1");

        assertEquals(partial + "续写段", result.text());
        assertTrue(journal.writes.stream().anyMatch(w -> w.round() == CandidateCheckpointStore.PARTIAL_DRAFT_ROUND
                && "h1".equals(w.hash())), journal.writes.toString());
    }

    /** 账本桩：model 直接执行 supplier 并记录节点名，write/recover 可观测。 */
    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        CreationPipelineService.CandidateCheckpoint recoverResult;
        final List<Write> writes = new java.util.ArrayList<>();
        final List<String> modelNodes = new java.util.ArrayList<>();

        record Write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String hash) { }

        @Override public void renew() { }
        @Override public <T> T model(String node, Supplier<T> call) {
            modelNodes.add(node);
            return call.get();
        }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) {
            writes.add(new Write(stage, round, artifact, tokens, checkedText, resumeInputHash));
        }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
            return recoverResult;
        }
        @Override public long recordedTokens() { return 0; }
    }
}
