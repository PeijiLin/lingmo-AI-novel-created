package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.ProposalCommitGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 终稿结算簇（Task 8 自 CreationPipelineService 拆出）：终稿采纳后的伏笔账本与
 * 正典提案结算。旁路闭环——任一路失败只记日志、绝不阻断出章；预览模式零副作用。
 * 逻辑与拆分前逐字一致，仅依赖收敛为 PlotThreadService + ProposalCommitGate（可空）。
 */
public final class LedgerSettler {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(LedgerSettler.class);

    /** 情节线程服务 */
    private final PlotThreadService plotThreadService;
    /** 提议Commit门禁类 */
    private final ProposalCommitGate proposalCommitGate;

    public LedgerSettler(PlotThreadService plotThreadService, ProposalCommitGate proposalCommitGate) {
        this.plotThreadService = plotThreadService;
        this.proposalCommitGate = proposalCommitGate;
    }

    /** 伏笔记账：Planner 声明的 PLANT/RESOLVE + 终稿内联标记（均在终稿采纳后入账） */
    public void settleLedger(PipelineRequest request, Long taskId, ChapterOutline outline, String draft, String writingNode) {
        if (request.isPreview()) {
            return;
        }
        if (outline != null && outline.getPlotOps() != null && !outline.getPlotOps().isEmpty()) {
            try {
                plotThreadService.applyPlotOperations(request.getBookId(), request.getChapterId(), outline.getPlotOps());
            } catch (Exception e) {
                log.error("伏笔意图入账失败: bookId={}", request.getBookId(), e);
            }
        }
        settlePlotLedger(request, draft);
        settleProposals(request, taskId, writingNode);
    }

    /**
     * 正典提案提交门（自主性改造 R3）：终稿采纳后统一裁定 Writer L2 暂存提案
     * （PENDING→ADOPTED 入正典 / REJECTED 生死冲突转作者仲裁）。旁路闭环：
     * 静默容错，失败保持 PENDING 待下次终稿重试，绝不阻断出章。
     * 仅在 Writer L2 生效（L1 路径无提案账，proposalsOf 空集直接跳过——零开销）。
     */
    public void settleProposals(PipelineRequest request, Long taskId, String writingNode) {
        if (request.isPreview() || proposalCommitGate == null || taskId == null || request.getBookId() == null) {
            return;
        }
        try {
            proposalCommitGate.settle(taskId, writingNode, request.getBookId(), request.getChapterId());
        } catch (Exception e) {
            log.warn("提案提交门异常（保持 PENDING 待重试）: taskId={}, error={}", taskId, e.getMessage());
        }
    }

    /**
     * 终稿采纳后结算伏笔账本：正文内联 <!--plot:--> 标记（大纲外新伏笔）入账。
     * 幂等（同描述已存在则跳过），失败不中断管道。
     */
    public void settlePlotLedger(PipelineRequest request, String draft) {
        if (request.isPreview() || draft == null || request.getBookId() == null) {
            return;
        }
        try {
            var marks = plotThreadService.extractInlinePlotMarks(draft);
            if (!marks.isEmpty()) {
                plotThreadService.recordInlinePlotMarks(request.getBookId(), request.getChapterId(), marks);
            }
        } catch (Exception e) {
            log.error("内联伏笔入账失败: bookId={}", request.getBookId(), e);
        }
    }
}
