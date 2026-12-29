package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.CriticL2Gateway;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.agent.WriterL2Gateway;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetExhaustedException;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetLevel;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.TaskCancellation;
import com.linpj.novel.create.module.creation.pipeline.candidate.DraftOutcome;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 主链路写作-评审回路（Task 8 自 CreationPipelineService 拆出）：
 * 首写（含断点恢复与 L2 分发）→ 首审（含 L2 分发与 L3 跳审）→ 重写回路
 * （收敛守卫 best-of/预算/轮次落账）。规则并入经 RuleCheckStage、写作执行经
 * WriterRetryExecutor、检查点经 CandidateCheckpointStore，本类只编排主链路
 * 轮次语义。逻辑与拆分前逐字一致。
 */
public final class WriterCriticLoop {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(WriterCriticLoop.class);

    /** 写作者智能体 */
    private final WriterAgent writerAgent;
    /** 评审智能体 */
    private final CriticAgent criticAgent;
    /** 写作者L2网关 */
    private final WriterL2Gateway writerL2Gateway;
    /** 评审L2网关 */
    private final CriticL2Gateway criticL2Gateway;
    /** 自治配置属性 */
    private final AutonomyProperties autonomyProperties;
    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 上下文装配服务 */
    private final ContextAssemblyService contextAssemblyService;
    /** 检查点服务 */
    private final NodeCheckpointService checkpointService;
    /** 产物存储 */
    private final StageArtifactStore artifactStore;
    /** 检查点存储 */
    private final CandidateCheckpointStore checkpointStore;
    /** 写作者重试执行器 */
    private final WriterRetryExecutor writerRetryExecutor;
    /** 规则检查阶段 */
    private final RuleCheckStage ruleCheckStage;
    /** 写作节点 */
    private final String writingNode;
    /** 评审节点 */
    private final String criticNode;
    /** 修订号预算比率 */
    private final double revisionBudgetRatio;
    /** 已采纳轮次 */
    private final int adoptedRound;
    /** 默认值RAGTopK */
    private final int defaultRagTopK;

    public WriterCriticLoop(WriterAgent writerAgent, CriticAgent criticAgent,
                            WriterL2Gateway writerL2Gateway, CriticL2Gateway criticL2Gateway,
                            AutonomyProperties autonomyProperties, CreationTaskService creationTaskService,
                            ContextAssemblyService contextAssemblyService, NodeCheckpointService checkpointService,
                            StageArtifactStore artifactStore, CandidateCheckpointStore checkpointStore,
                            WriterRetryExecutor writerRetryExecutor, RuleCheckStage ruleCheckStage,
                            String writingNode, String criticNode, double revisionBudgetRatio, int adoptedRound,
                            int defaultRagTopK) {
        this.writerAgent = writerAgent;
        this.criticAgent = criticAgent;
        this.writerL2Gateway = writerL2Gateway;
        this.criticL2Gateway = criticL2Gateway;
        this.autonomyProperties = autonomyProperties;
        this.creationTaskService = creationTaskService;
        this.contextAssemblyService = contextAssemblyService;
        this.checkpointService = checkpointService;
        this.artifactStore = artifactStore;
        this.checkpointStore = checkpointStore;
        this.writerRetryExecutor = writerRetryExecutor;
        this.ruleCheckStage = ruleCheckStage;
        this.writingNode = writingNode;
        this.criticNode = criticNode;
        this.revisionBudgetRatio = revisionBudgetRatio;
        this.adoptedRound = adoptedRound;
        this.defaultRagTopK = defaultRagTopK;
    }

    /** 运行写作者评审循环 */
    public DraftOutcome runWriterCriticLoop(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                             StageUsage usage, ChapterOutline outline, int writerIndex,
                                             int total, Map<String, Boolean> features, ChapterBudget budget) {
        // —— Writer 首轮 ——
        TaskCancellation.check(creationTaskService, taskId); // 用户取消：阶段边界协作中止
        BudgetGuard.guardForGeneration(budget, taskId, "Writer 首写"); // 预算止损（L4）：Planner 产物已落库，转人工
        emitter.emitStage(StageEvent.started(StageCode.WRITING, writerIndex, total));
        creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
        WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, outline);
        BudgetGuard.applyBudgetRagLimit(writerContext, budget, defaultRagTopK); // L1+ 预警：RAG 召回减半
        // F2 第二批：首写断点恢复——同任务同输入的首写已成功且产物仍在 artifact → 恢复成稿不重写。
        // 输入指纹与落账侧完全同构（outline/用户指令），hash 一致即输入未变；产物读回失败回退正常执行
        String writerInputHash = CandidateCheckpointStore.sha256Of("outline=" + outline + "|direct=" + request.getUserInput());
        String resumedDraft = null;
        if (checkpointService != null && checkpointService.isResumable(taskId, writingNode, writerInputHash)) {
            resumedDraft = artifactStore.loadArtifactText(taskId, StageCode.WRITING, 1);
            if (resumedDraft != null) {
                log.info("断点续跑：恢复 WRITING:1 成稿（不重写，零重复计费）: taskId={}", taskId);
                // SSE 语义：恢复稿不发增量 content（不是正在生成），仅落一次带 resume 标记的 REVISION 供前端重置缓冲并提示续写恢复
                emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1, true));
                emitter.emitContent(resumedDraft);
            }
        }
        WriterAgent.WriteResult writeResult = resumedDraft != null
                ? new WriterAgent.WriteResult(resumedDraft, 0L) // 恢复稿零计费（token 已在首跑入账）
                : writeFirstDraft(request, taskId, emitter, writerContext, features);
        // 恢复稿：artifact 里已有首跑落库的同一份成稿，不再重复插入（读回侧取最新一条不受影响）
        if (resumedDraft == null) {
            artifactStore.saveArtifact(taskId, StageCode.WRITING, 1, Map.of("text", writeResult.text()), writeResult.tokens());
        }
        usage.addTokens(writeResult.tokens());
        usage.setStages(usage.getStages() + 1);
        // F2：首写节点旁路落账（输入指纹=大纲；恢复路径 markSucceeded 幂等跳过）
        checkpointStore.markNodeSucceeded(taskId, writingNode, writerInputHash, writeResult.tokens(), resumedDraft != null ? "resumed" : null);

        // —— Critic 首审（N5 规则校验并入：阻塞级 HIGH 违规与 Critic 问题同构参与重写触发）——
        // 预算止损（L4）：连评审的钱也不花（超限 20% 后停笔——正文已在 artifact，转人工）；
        TaskCancellation.check(creationTaskService, taskId); // 用户取消：阶段边界协作中止
        // 预算触顶（L3）：Critic 让路（硬校验与安全防线继续；RuleChecker 在 reviewWithRules 内不受预算影响）
        BudgetGuard.guardForGeneration(budget, taskId, "Critic 首审");
        emitter.emitStage(StageEvent.started(StageCode.CRITIC, writerIndex + 1, total));
        creationTaskService.advanceStage(taskId, StageCode.CRITIC.name());
        String criticInputHash = CandidateCheckpointStore.sha256Of("draft=" + writeResult.text());
        CriticAgent.ReviewResult firstReview = null;
        // F2 第二批：首审断点恢复——同任务同待审正文的 CRITIC:1 已成功且评审产物仍在 → 恢复报告不重审
        // （恢复稿零计费；评审事件照常下发，供前端还原六维墨评）
        if (checkpointService != null && !(budget != null && budget.level().atLeast(BudgetLevel.L3))
                && checkpointService.isResumable(taskId, criticNode, criticInputHash)) {
            ReviewReport resumedReport = artifactStore.loadArtifactReport(taskId, StageCode.CRITIC, 1);
            if (resumedReport != null) {
                log.info("断点续跑：恢复 CRITIC:1 评审报告（不重审，零重复计费）: taskId={}", taskId);
                firstReview = new CriticAgent.ReviewResult(resumedReport, 0L);
                emitter.emitStage(StageEvent.review(resumedReport));
            }
        }
        if (firstReview == null) {
            CriticAgent.ReviewResult baseReview;
            if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
                log.warn("预算触顶（L3）：跳过 Critic 首审（降级），规则校验与安全防线保留: taskId={}", taskId);
                budget.markDegraded();
                baseReview = ReviewDecisions.degradedPassReview("预算触顶 L3：跳过首审（评审降级保护）");
            } else {
                baseReview = reviewDraft(request, taskId, emitter, criticNode, writeResult.text(), outline);
            }
            firstReview = ruleCheckStage.reviewWithRules(request, taskId, writeResult.text(), outline, baseReview, features);
            artifactStore.saveArtifact(taskId, StageCode.CRITIC, 1, firstReview.report(), firstReview.tokens());
            usage.addTokens(firstReview.tokens());
            usage.setStages(usage.getStages() + 1);
            // F2：首审节点旁路落账（输入指纹=待审正文；L3 预算跳审不落账——未执行的事实不入账）
            if (baseReview.tokens() > 0) {
                checkpointStore.markNodeSucceeded(taskId, criticNode, criticInputHash, firstReview.tokens(), null);
            }
        }

        return rewriteLoop(request, taskId, emitter, usage, outline, writerContext,
                writeResult.text(), firstReview.report(), writerIndex, total, features, writeResult.tokens(), budget);
    }

    /**
     * 重写回路（止损：总轮数 <= maxRewriteRounds，硬上限 3）。
     *
     * convergenceGuard 开启（v2.0 M3-D1/D2/D3，收敛控制器）：
     * - best-of 追踪：历史最优稿/报告留档，新稿劣于最优时回滚最优版本并强制出循环（成对比较判定，
     *   绝对分只做门槛——评审 N1：跨调用漂移不可用于跨轮比较）
     * - 循环预算：修订累计 token（含判优调用）超首写 40% 强制出循环（S10 校准前的相对口径）
     * - 轮次落账：采纳轮次/回滚/未达标写入 artifact（ADOPTED_ROUND，断点续跑 F2 的轮次恢复数据源）
     * 关闭（默认）：现状语义（轮次上限 + HIGH/MEDIUM 触发规则，每轮最新即终稿）。
     *
     * @param firstReport     首审报告（择优稿场景为胜稿的评审报告，不再重复首审）
     * @param baseWriteTokens 首写（或择优胜稿）的 token——修订预算的基准
     */
    public DraftOutcome rewriteLoop(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                     StageUsage usage, ChapterOutline outline, WriterContext writerContext,
                                     String draft, ReviewReport firstReport, int writerIndex, int total,
                                     Map<String, Boolean> features, long baseWriteTokens, ChapterBudget budget) {
        boolean guard = Boolean.TRUE.equals(features.get("convergenceGuard"));
        ReviewReport report = firstReport;
        String bestDraft = draft;
        ReviewReport bestReport = firstReport;
        int adopted = 1;
        long revisionTokens = 0;
        boolean rolledBack = false;
        boolean budgetExhausted = false;
        int round = 1;
        // 预算紧缩（L2）：K=1 且仅修 HIGH（设计 5.4）——预算档位实时评估（重写前重算）
        boolean tightenOnlyHigh = budget != null && budget.level().atLeast(BudgetLevel.L2);
        if (tightenOnlyHigh) {
            log.warn("预算紧缩（L2+）：重写轮数压至 K=1 且仅修 HIGH 问题: taskId={}", taskId);
        }
        int roundsLimit = tightenOnlyHigh ? 1 : request.getMaxRewriteRounds();
        while (!report.isApproved() && round <= roundsLimit && ReviewDecisions.shouldRewrite(report, round, tightenOnlyHigh)) {
            // 用户取消：每轮重写前协作中止（已产出的轮次产物保留在 artifact）
            TaskCancellation.check(creationTaskService, taskId);
            // 章级预算档位（L2-L4，实时：每轮重写前重算）
            if (budget != null) {
                if (budget.level().atLeast(BudgetLevel.L4)) {
                    throw new BudgetExhaustedException(String.format(
                            "章级预算止损（L4）：修订循环第 %d 轮前停笔——已完成产物已落库，转人工决策", round));
                }
                if (budget.level().atLeast(BudgetLevel.L3)) {
                    // 预算触顶（L3）：终止修订循环（当前稿出章，unmet 落账待人审）；规则与安全不受影响
                    log.warn("预算触顶（L3）：终止修订循环（当前稿出章+unmet 落账）: taskId={}, round={}", taskId, round);
                    budget.markDegraded();
                    break;
                }
            }
            // 循环预算硬止损（M3-D3）：修订累计 token 超首写 40% -> 强制出循环（防无限烧钱，
            // 不可达 pass 时及时止损）。与 convergenceGuard 无关（默认关闭时同样生效）：
            // 首写 token 为 0（断点恢复稿零计费）时基准不可用，跳过该维（由轮次上限兜底）
            if (baseWriteTokens > 0 && revisionTokens > revisionBudgetRatio * baseWriteTokens) {
                budgetExhausted = true;
                log.warn("修订预算耗尽（累计 {} token / 首写 {} token），强制出循环: taskId={}",
                        revisionTokens, baseWriteTokens, taskId);
                break; // 客户端缓冲已持有当前稿全文（流式外发），无需重置信号
            }
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
            creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
            WriterAgent.WriteResult rewriteResult = writerRetryExecutor.writeWithRetry(writerContext, emitter, report, draft,
                    null, null, resumeOptions(features));
            saveManifestIfPresent(taskId, "writer", round + 1, writerContext.getPromptManifest());
            artifactStore.saveArtifact(taskId, StageCode.WRITING, round + 1,
                    Map.of("text", rewriteResult.text()), rewriteResult.tokens());
            usage.addTokens(rewriteResult.tokens());
            usage.setStages(usage.getStages() + 1);
            revisionTokens += rewriteResult.tokens();
            draft = rewriteResult.text();

            emitter.emitStage(StageEvent.started(StageCode.CRITIC, writerIndex + 1, total));
            creationTaskService.advanceStage(taskId, StageCode.CRITIC.name());
            CriticAgent.ReviewResult baseRecheck = reviewDraft(request, taskId, emitter,
                    "CRITIC:" + (round + 1), draft, outline);
            CriticAgent.ReviewResult recheck =
                    ruleCheckStage.reviewWithRules(request, taskId, draft, outline, baseRecheck, features);
            artifactStore.saveArtifact(taskId, StageCode.CRITIC, round + 1, recheck.report(), recheck.tokens());
            usage.addTokens(recheck.tokens());
            usage.setStages(usage.getStages() + 1);
            revisionTokens += recheck.tokens();
            report = recheck.report();

            if (guard) {
                // best-of 判定（M3-D2）：新稿（挑战者 A）vs 历史最优（擂主 B）；TIE 保守保持擂主
                CriticAgent.CompareResult verdict =
                        compareDrafts(request, usage, outline, draft, bestDraft);
                revisionTokens += verdict.tokens();
                if (verdict.aWins()) {
                    bestDraft = draft;
                    bestReport = report;
                    adopted = round + 1;
                } else {
                    // 新稿劣于或未胜过历史最优：回滚最优版本并终止循环（LLM 修订不是单调改进算子）
                    rolledBack = true;
                    log.info("修订回滚：新稿未胜过历史最优(采纳轮次 {}), 回滚: taskId={}", adopted, taskId);
                    emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
                    emitter.emitContent(bestDraft);
                    draft = bestDraft;
                    report = bestReport;
                    break;
                }
            } else {
                adopted = round + 1;
            }
            round++;
        }
        if (guard) {
            // 轮次落账（M3-D1）：采纳轮次/回滚/预算/未达标留档；未达标待人审队列（M3-D6/P2 卡点）接管
            artifactStore.saveArtifact(taskId, StageCode.CRITIC, adoptedRound, Map.of(
                    "adoptedRound", adopted,
                    "rolledBack", rolledBack,
                    "budgetExhausted", budgetExhausted,
                    "unmet", !report.isApproved()), 0);
        }
        return new DraftOutcome(draft, !report.isApproved(), adopted, rolledBack, report);
    }

    /**
     * 成对比较封装（M3-D2）：判优调用失败保守归 TIE（保持擂主/现状稿）。
     * 判优 token 计入修正预算（usage 与 revisionTokens 均计入）。
     */
    public CriticAgent.CompareResult compareDrafts(PipelineRequest request, StageUsage usage,
                                                    ChapterOutline outline, String draftA, String draftB) {
        try {
            CriticContext context = contextAssemblyService.assembleCriticContext(request, draftA, outline);
            if (request.getAuthorDirective() != null && !request.getAuthorDirective().isBlank()) {
                context.setAuthorDirective(request.getAuthorDirective());
            }
            CriticAgent.CompareResult verdict = criticAgent.compare(context, draftA, draftB);
            usage.addTokens(verdict.tokens());
            return verdict;
        } catch (Exception e) {
            log.warn("成对比较调用失败，保守保持既有稿: {}", e.getMessage());
            return new CriticAgent.CompareResult("TIE", "判优调用失败，保守保持既有稿", 0);
        }
    }

    /**
     * Writer 首写执行（自主性改造 R2a：L2/L1 单点分发——首写位 WRITING:1）。
     *
     * L2 分支（autonomy.enabled + 矩阵命中 + 依赖齐备）：WriterL2Gateway 有界循环
     *（工具取证→提案暂存→收口），内建降级链；L2 故障/返回空走安全网回 L1 现状路径
     * （writeWithRetry 的重试+流式拦截语义保留——L2 试点绝不阻断管道）。
     * 重写轮次与 PRECISE 双稿保持 L1（绞杀者逐步，R2b/R3 再评估）。
     */
    /** 把装配清单落 CONTEXT 产物（清单缺位时跳过；存储故障已在 store 内静默） */
    private void saveManifestIfPresent(Long taskId, String agent, int round,
                                       com.linpj.novel.create.module.creation.agent.context.PromptManifest manifest) {
        if (taskId != null && manifest != null && artifactStore != null) {
            artifactStore.saveManifest(taskId, agent, round, manifest);
        }
    }

    /** 从节点 id（如 CRITIC:1）解析轮次序号；解析失败回落 1 */
    private static int roundOfNode(String nodeId) {
        try {
            return Integer.parseInt(nodeId.substring(nodeId.lastIndexOf(':') + 1));
        } catch (Exception e) {
            return 1;
        }
    }

    /** 由合并后的 features 构造断点续写选项（主链路读请求级值；未开 = DISABLED 等价） */
    public static WriterRetryExecutor.ResumeOptions resumeOptions(Map<String, Boolean> features) {
        return new WriterRetryExecutor.ResumeOptions(
                features != null && Boolean.TRUE.equals(features.get("partialResume")), null);
    }

    /** 写入第一项草稿 */
    public WriterAgent.WriteResult writeFirstDraft(PipelineRequest request, Long taskId,
                                                    ProgressEmitter emitter, WriterContext writerContext,
                                                    Map<String, Boolean> features) {
        if (autonomyProperties != null && writerL2Gateway != null && taskId != null
                && autonomyProperties.isL2(request.getMode(), AutonomyProperties.NODE_WRITER,
                request.getAutonomyOverrides())) {
            try {
                WriterAgent.WriteResult result =
                        writerL2Gateway.write(request, writerContext, taskId, writingNode, emitter);
                if (result != null && result.text() != null && !result.text().isBlank()) {
                    return result;
                }
                log.warn("Writer L2 返回空（安全网回 L1）: taskId={}", taskId);
            } catch (Exception e) {
                log.warn("Writer L2 网关异常（安全网回 L1）: taskId={}, error={}", taskId, e.getMessage());
            }
        }
        WriterAgent.WriteResult result = writerRetryExecutor.writeWithRetry(writerContext, emitter, null, null,
                null, null, resumeOptions(features));
        saveManifestIfPresent(taskId, "writer", 1, writerContext.getPromptManifest());
        return result;
    }

    /**
     * Critic 执行（自主性改造 R1a：L2/L1 单点分发）。
     *
     * L2 分支（autonomy.enabled + REFINED/PRECISE 矩阵命中 + 依赖齐备）：CriticL2Gateway
     * 有界循环（工具取证→收口），内建降级链（预算型→L1 / 契约型→降级报告转人审）；
     * L2 故障安全网回 L1 现状调用（L2 试点绝不阻断管道——与 Critic 故障降级同哲学）。
     * 其余情形：L1 现状逻辑逐字节不变。
     */
    public CriticAgent.ReviewResult reviewDraft(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                                String criticNodeId, String draft, ChapterOutline outline) {
        return reviewDraft(request, taskId, emitter, criticNodeId, draft, outline, true);
    }

    /**
     * @param announceReview 是否即时下发 REVIEW 事件。PRECISE 双稿会评审两遍，
     *                       只在最终采纳稿确定后下发一次，避免乙稿分数覆盖甲稿
     */
    public CriticAgent.ReviewResult reviewDraft(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                                String criticNodeId, String draft, ChapterOutline outline,
                                                boolean announceReview) {
        CriticContext criticContext = contextAssemblyService.assembleCriticContext(request, draft, outline);
        if (request.getAuthorDirective() != null && !request.getAuthorDirective().isBlank()) {
            criticContext.setAuthorDirective(request.getAuthorDirective());
        }
        if (autonomyProperties != null && criticL2Gateway != null && taskId != null
                && autonomyProperties.isL2(request.getMode(), AutonomyProperties.NODE_CRITIC,
                request.getAutonomyOverrides())) {
            try {
                CriticAgent.ReviewResult reviewed =
                        criticL2Gateway.review(request, criticContext, taskId, criticNodeId, emitter);
                if (reviewed != null) {
                    if (announceReview) {
                        emitter.emitStage(StageEvent.review(reviewed.report()));
                    }
                    saveManifestIfPresent(taskId, "critic", roundOfNode(criticNodeId), criticContext.getPromptManifest());
                    return reviewed;
                }
            } catch (Exception e) {
                log.warn("Critic L2 网关异常（安全网回 L1）: taskId={}, node={}, error={}",
                        taskId, criticNodeId, e.getMessage());
            }
        }
        CriticAgent.ReviewResult result = reviewDraftL1(criticContext);
        saveManifestIfPresent(taskId, "critic", roundOfNode(criticNodeId), criticContext.getPromptManifest());
        // 六维墨评随 SSE 下发：前端在审校阶段即时画横条，低于阈值的维度点朱砂
        if (announceReview && result != null && result.report() != null) {
            emitter.emitStage(StageEvent.review(result.report()));
        }
        return result;
    }

    /** L1 现状调用：失败降级视为通过（Critic 假阳性会把对的改坏，宁可放过不可改错） */
    private CriticAgent.ReviewResult reviewDraftL1(CriticContext criticContext) {
        try {
            return criticAgent.review(criticContext);
        } catch (Exception e) {
            log.warn("Critic 调用失败，降级视为通过: {}", e.getMessage());
            ReviewReport fallback = new ReviewReport();
            fallback.setApproved(true);
            fallback.setOverallScore(7);
            fallback.setSummary("Critic 故障降级：视为通过（" + e.getMessage() + "）");
            return new CriticAgent.ReviewResult(fallback, 0);
        }
    }
}
