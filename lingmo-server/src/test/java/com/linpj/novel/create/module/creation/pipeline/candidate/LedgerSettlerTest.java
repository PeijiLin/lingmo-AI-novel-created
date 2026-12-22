package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlotOperation;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.ProposalCommitGate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 终稿结算簇（Task 8 自 CreationPipelineService 拆出）：预览零副作用；
 * 大纲伏笔意图与内联标记双路入账；任一路失败只记日志不阻断其余结算与出章。
 */
class LedgerSettlerTest {

    private PipelineRequest request(boolean preview) {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setPreview(preview);
        return request;
    }

    @Test
    void previewSkipsAllSettlement() {
        PlotThreadService plotThread = mock(PlotThreadService.class);
        ProposalCommitGate gate = mock(ProposalCommitGate.class);
        LedgerSettler settler = new LedgerSettler(plotThread, gate);

        settler.settleLedger(request(true), 42L, new ChapterOutline(), "正文", "WRITING:1");

        verifyNoInteractions(plotThread, gate);
    }

    @Test
    void outlineOpsAndInlineMarksBothSettle() {
        PlotThreadService plotThread = mock(PlotThreadService.class);
        ProposalCommitGate gate = mock(ProposalCommitGate.class);
        when(plotThread.extractInlinePlotMarks("正文")).thenReturn(List.of("新伏笔一"));
        ChapterOutline outline = new ChapterOutline();
        outline.setPlotOps(List.of(new PlotOperation()));
        LedgerSettler settler = new LedgerSettler(plotThread, gate);

        settler.settleLedger(request(false), 42L, outline, "正文", "WRITING:1");

        verify(plotThread).applyPlotOperations(7L, 11L, outline.getPlotOps());
        verify(plotThread).recordInlinePlotMarks(7L, 11L, List.of("新伏笔一"));
        verify(gate).settle(42L, "WRITING:1", 7L, 11L);
    }

    @Test
    void outlineOpsFailureDoesNotBlockRemainingSettlement() {
        PlotThreadService plotThread = mock(PlotThreadService.class);
        ProposalCommitGate gate = mock(ProposalCommitGate.class);
        doThrow(new RuntimeException("db down")).when(plotThread)
                .applyPlotOperations(any(), any(), any());
        when(plotThread.extractInlinePlotMarks("正文")).thenReturn(List.of());
        ChapterOutline outline = new ChapterOutline();
        outline.setPlotOps(List.of(new PlotOperation()));
        LedgerSettler settler = new LedgerSettler(plotThread, gate);

        assertDoesNotThrow(() -> settler.settleLedger(request(false), 42L, outline, "正文", "WRITING:1"));
        verify(gate).settle(42L, "WRITING:1", 7L, 11L);
    }

    @Test
    void settlePlotLedgerSkipsRecordWhenNoMarks() {
        PlotThreadService plotThread = mock(PlotThreadService.class);
        when(plotThread.extractInlinePlotMarks("正文")).thenReturn(List.of());
        LedgerSettler settler = new LedgerSettler(plotThread, null);

        settler.settlePlotLedger(request(false), "正文");
        settler.settlePlotLedger(request(false), null);

        verify(plotThread, never()).recordInlinePlotMarks(any(), any(), any());
    }

    @Test
    void settleProposalsSwallowsGateFailureAndToleratesAbsentGate() {
        ProposalCommitGate gate = mock(ProposalCommitGate.class);
        doThrow(new RuntimeException("gate down")).when(gate).settle(any(), any(), any(), any());
        LedgerSettler settler = new LedgerSettler(mock(PlotThreadService.class), gate);

        assertDoesNotThrow(() -> settler.settleProposals(request(false), 42L, "WRITING:1"));
        assertDoesNotThrow(() -> settler.settleProposals(request(false), null, "WRITING:1"));
        assertDoesNotThrow(() -> new LedgerSettler(mock(PlotThreadService.class), null)
                .settleProposals(request(false), 42L, "WRITING:1"));
    }
}
