package com.linpj.novel.create.module.creation.pipeline.candidate;

import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetLevel;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 候选检查点恢复簇（Task 8 自 CreationPipelineService 拆出）：候选链路的写作/审查
 * 检查点恢复与落账、正文与写作输入指纹、节点成功旁路落账、候选审查预算拒绝。
 *
 * <p>类型层不动：CandidateJournal/CandidateCheckpoint/CandidateRejected 仍是
 * CreationPipelineService 的嵌套公共类型（外部按该名引用），本类只收拢行为。
 * 恢复语义与拆分前逐字一致：指纹不符或 JSON 损坏一律降级为未命中（null），
 * 落账故障静默（旁路能力绝不阻断管道续跑资格之外的任何语义）。
 */
public final class CandidateCheckpointStore {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(CandidateCheckpointStore.class);

    /** 半截稿断点检查点轮次标记（避开正常轮次 1..3 与既有保留轮次；tokens 记 0 防重复计费） */
    public static final int PARTIAL_DRAFT_ROUND = 93;

    /** 检查点服务 */
    private final NodeCheckpointService checkpointService;

    public CandidateCheckpointStore(NodeCheckpointService checkpointService) {
        this.checkpointService = checkpointService;
    }

    /** 节点成功旁路落账（薄封装：服务缺位/故障静默——续跑资格损失绝不阻断管道） */
    public void markNodeSucceeded(Long taskId, String nodeId, String inputHash, long tokens, String note) {
        if (checkpointService == null) {
            return;
        }
        try {
            checkpointService.markSucceeded(taskId, nodeId, inputHash,
                    (int) Math.min(Integer.MAX_VALUE, Math.max(0, tokens)), note);
        } catch (Exception e) {
            // 自防：服务层静默之外的任何故障（mock/半初始化）也不得反向影响节点语义
            log.debug("checkpoint 落账异常（忽略）: runId={}, node={}, error={}", taskId, nodeId, e.getMessage());
        }
    }

    /** 节点可复用判定（薄封装：服务缺位/故障视为不可复用——宁可重做不可误跳） */
    public boolean isNodeResumable(Long taskId, String nodeId, String inputHash) {
        if (checkpointService == null || taskId == null || nodeId == null || inputHash == null) {
            return false;
        }
        try {
            return checkpointService.isResumable(taskId, nodeId, inputHash);
        } catch (Exception e) {
            log.debug("checkpoint 复用判定异常（按不可复用处理）: runId={}, node={}, error={}",
                    taskId, nodeId, e.getMessage());
            return false;
        }
    }

    /** Planner 节点输入指纹（复用判据：作者指令/章节未变才可恢复产物） */
    public static String planningInputHash(PipelineRequest request) {
        return sha256Of("book=" + request.getBookId()
                + "|chapter=" + request.getChapterId()
                + "|input=" + request.getUserInput()
                + "|type=" + request.getCreationType());
    }

    /** 内容指纹（节点输入哈希的通用口径：null 容忍拼接） */
    public static String sha256Of(String content) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of()
                    .formatHex(digest.digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // SHA-256 不可用时退化 hash：仍可区分输入变更（弱化但非失效）
            return Integer.toHexString(content.hashCode());
        }
    }

    /** 确保候选评审预算 */
    public static void requireCandidateReviewBudget(ChapterBudget budget) {
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            throw new CreationPipelineService.CandidateRejected("预算不足，无法完成候选审查");
        }
    }

    /** 写作输入记录类 */
    private record WritingInput(String draft, ReviewReport review) {}

    /** Saved写作记录类 */
    private record SavedWriting(String text) {}

    /** 文本哈希 */
    public static String textHash(String draft) {
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(draft));
    }

    /** 写作输入哈希 */
    public static String writingInputHash(String draft, ReviewReport review) {
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(new WritingInput(draft, review)));
    }

    /** 恢复写作 */
    public String recoverWriting(CreationPipelineService.CandidateJournal journal, int round, String inputHash) {
        var saved = journal.recover(StageCode.WRITING, round, inputHash);
        if (saved == null) {
            return null;
        }
        try {
            SavedWriting writing = JsonUtil.fromJson(saved.artifact(), SavedWriting.class);
            return writing != null && !ChapterText.isEmpty(writing.text()) && textHash(writing.text()).equals(saved.checkedHash())
                    ? writing.text() : null;
        } catch (RuntimeException e) {
            log.warn("候选写作检查点不可读取 round={}", round);
            return null;
        }
    }

    /** 半截稿断点产物结构（与 WriterRetryExecutor 落盘的 {"text","partial":true} 对应） */
    private record PartialWriting(String text, boolean partial) {}

    /**
     * 恢复跨代半截稿断点：只认 WRITING:93 + partial 标记 + 文本指纹一致 + 达最小长度，
     * 任一不满足返回 null（走正常整章写作，宁可重写不可用错稿）。
     */
    public String recoverPartialWriting(CreationPipelineService.CandidateJournal journal, String inputHash, int minChars) {
        var saved = journal.recover(StageCode.WRITING, PARTIAL_DRAFT_ROUND, inputHash);
        if (saved == null) {
            return null;
        }
        try {
            PartialWriting partial = JsonUtil.fromJson(saved.artifact(), PartialWriting.class);
            return partial != null && partial.partial() && partial.text() != null
                    && partial.text().length() >= minChars
                    && textHash(partial.text()).equals(saved.checkedHash()) ? partial.text() : null;
        } catch (RuntimeException e) {
            log.warn("候选半截稿断点不可读取 inputHash={}", inputHash);
            return null;
        }
    }

    /** 保存候选写作 */
    public void saveCandidateWriting(CreationPipelineService.CandidateJournal journal, int round,
                                     WriterAgent.WriteResult result, String inputHash) {
        journal.write(StageCode.WRITING, round, Map.of("text", result.text()), result.tokens(),
                result.text(), inputHash);
    }

    /** 恢复评审 */
    public ReviewReport restoreReview(CreationPipelineService.CandidateCheckpoint saved, String inputHash) {
        if (saved == null || !inputHash.equals(saved.checkedHash())) {
            return null;
        }
        try {
            ReviewReport report = JsonUtil.fromJson(saved.artifact(), ReviewReport.class);
            return report != null && report.getOverallScore() != null ? report : null;
        } catch (RuntimeException e) {
            log.warn("候选审查检查点不可读取");
            return null;
        }
    }
}
