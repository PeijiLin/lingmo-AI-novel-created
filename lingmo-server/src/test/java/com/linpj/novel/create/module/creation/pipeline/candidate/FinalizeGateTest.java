package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;

/**
 * 主链路定稿关口（Task 8 自 CreationPipelineService 拆出）：无命中落 PASS；
 * 命中修复式改写一次——干净采用 REWRITE、仍命中照常交付进人审（不硬拒绝）；
 * 预览模式 dryRun 不写审计但仍落 artifact；gate 自身任何故障退回原文 UNVERIFIED。
 */
class FinalizeGateTest {

    private static final String DRAFT = "含命中词的定稿正文";
    private static final SensitiveTerms.Hit HIT = new SensitiveTerms.Hit("命中词", "TEST", 2);
    private static final int POST_GATE_ROUND = 95;

    private final FinalDraftGate finalDraftGate = mock(FinalDraftGate.class);
    private final WriterAgent writerAgent = mock(WriterAgent.class);
    private final ContextAssemblyService contextAssembly = mock(ContextAssemblyService.class);
    private final StageArtifactStore artifactStore = mock(StageArtifactStore.class);

    private FinalizeGate gate() {
        return new FinalizeGate(finalDraftGate, writerAgent, contextAssembly, artifactStore, POST_GATE_ROUND);
    }

    private PipelineRequest request(boolean preview) {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setPreview(preview);
        return request;
    }

    @Test
    void missingGateOrBlankDraftIsUnverified() {
        var noGate = new FinalizeGate(null, writerAgent, contextAssembly, artifactStore, POST_GATE_ROUND);
        var result = noGate.gateBeforeFinalize(request(false), 42L, null, DRAFT);
        assertEquals(SafetyDisposition.UNVERIFIED, result.safetyDisposition());
        assertEquals(DRAFT, result.text());

        assertEquals(SafetyDisposition.UNVERIFIED,
                gate().gateBeforeFinalize(request(false), 42L, null, "  ").safetyDisposition());
        assertEquals(SafetyDisposition.UNVERIFIED,
                gate().gateBeforeFinalize(request(false), 42L, null, null).safetyDisposition());
    }

    @Test
    void cleanDraftPassesWithAuditRecord() {
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of());

        var result = gate().gateBeforeFinalize(request(false), 42L, null, DRAFT);

        assertEquals(SafetyDisposition.PASSED, result.safetyDisposition());
        assertFalse(result.repaired());
        verify(finalDraftGate).recordPass(7L, 11L, DRAFT.length());
    }

    @Test
    void cleanDraftInPreviewWritesNoAudit() {
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of());

        var result = gate().gateBeforeFinalize(request(true), 42L, null, DRAFT);

        assertEquals(SafetyDisposition.PASSED, result.safetyDisposition());
        verify(finalDraftGate, never()).recordPass(any(), any(), any(Integer.class));
    }

    @Test
    void hitRepairedCleanAdoptsRewriteAndSavesArtifact() {
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of(HIT));
        when(contextAssembly.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any()))
                .thenReturn(new WriterAgent.WriteResult("修复后干净稿", 21L));
        when(finalDraftGate.scan("修复后干净稿")).thenReturn(List.of());

        var result = gate().gateBeforeFinalize(request(false), 42L, null, DRAFT);

        assertEquals(SafetyDisposition.REPAIRED, result.safetyDisposition());
        assertEquals("修复后干净稿", result.text());
        verify(finalDraftGate).recordRewrite(7L, 11L, List.of(HIT), "修复后干净稿".length());
        ArgumentCaptor<Object> artifactCaptor = ArgumentCaptor.forClass(Object.class);
        verify(artifactStore).saveArtifact(eq(42L), eq(StageCode.WRITING), eq(POST_GATE_ROUND), artifactCaptor.capture(), eq(21L));
        @SuppressWarnings("unchecked")
        Map<String, Object> saved = (Map<String, Object>) artifactCaptor.getValue();
        assertEquals(FinalDraftGate.ACTION_REWRITE, saved.get("action"));
        assertEquals(false, saved.get("preview"));
    }

    @Test
    void hitStillPresentAfterRepairGoesToManualReviewWithoutBlocking() {
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of(HIT));
        when(contextAssembly.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any()))
                .thenReturn(new WriterAgent.WriteResult("仍命中稿", 9L));
        when(finalDraftGate.scan("仍命中稿")).thenReturn(List.of(HIT));

        var result = gate().gateBeforeFinalize(request(false), 42L, null, DRAFT);

        assertEquals(SafetyDisposition.MANUAL_REVIEW, result.safetyDisposition());
        assertTrue(result.repaired());
        verify(finalDraftGate).recordManualReview(7L, 11L, List.of(HIT), "仍命中稿".length());
    }

    @Test
    void gateFailureFallsBackToOriginalDraft() {
        when(finalDraftGate.scan(any())).thenThrow(new RuntimeException("wordlist down"));

        var result = gate().gateBeforeFinalize(request(false), 42L, null, DRAFT);

        assertEquals(SafetyDisposition.UNVERIFIED, result.safetyDisposition());
        assertEquals(DRAFT, result.text());
        assertFalse(result.repaired());
    }

    @Test
    void rewriteFailureAlsoFallsBackToOriginalDraft() {
        when(finalDraftGate.scan(DRAFT)).thenReturn(List.of(HIT));
        when(contextAssembly.assembleWriterContext(any(), any())).thenReturn(mock(WriterContext.class));
        when(writerAgent.rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any()))
                .thenThrow(new RuntimeException("writer down"));

        var result = gate().gateBeforeFinalize(request(false), 42L, null, DRAFT);

        assertEquals(SafetyDisposition.UNVERIFIED, result.safetyDisposition());
        assertEquals(DRAFT, result.text());
    }
}
