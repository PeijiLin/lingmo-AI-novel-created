package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.common.config.properties.PipelineFeatures;
import com.linpj.novel.create.module.creation.service.CostLedgerService;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.StreamGuard;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetLevel;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.candidate.DraftOutcome;
import com.linpj.novel.create.module.creation.pipeline.candidate.FinalizeGate;
import com.linpj.novel.create.module.creation.pipeline.candidate.GatedDraft;
import com.linpj.novel.create.module.creation.pipeline.candidate.LedgerSettler;
import com.linpj.novel.create.module.creation.pipeline.stage.PlanOutcome;
import com.linpj.novel.create.module.creation.pipeline.stage.PlanningStage;
import com.linpj.novel.create.module.creation.pipeline.stage.PolishStage;
import com.linpj.novel.create.module.creation.pipeline.stage.ReviewDecisions;
import com.linpj.novel.create.module.creation.pipeline.stage.RuleCheckStage;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterCriticLoop;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 模式编排（Task 8 自 CreationPipelineService 拆出）：FAST/STANDARD/REFINED/PRECISE
 * 四种拓扑的阶段编排——规划、双稿择优、伏笔记账、定稿关口与润色的串接顺序与
 * 降级合并语义集中于此；各阶段执行体在既有协作者（PlanningStage/WriterCriticLoop/
 * PolishStage/FinalizeGate/LedgerSettler）内。逻辑与拆分前逐字一致。
 */
public final class ModeOrchestrator {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(ModeOrchestrator.class);

    /** 写作者智能体 */
    private final WriterAgent writerAgent;
    /** 写作者评审循环 */
    private final WriterCriticLoop writerCriticLoop;
    /** 计划制定阶段 */
    private final PlanningStage planningStage;
    /** 润色阶段 */
    private final PolishStage polishStage;
    /** 定稿门禁 */
    private final FinalizeGate finalizeGate;
    /** 账本Settler类 */
    private final LedgerSettler ledgerSettler;
    /** 产物存储 */
    private final StageArtifactStore artifactStore;
    /** 写作者重试执行器 */
    private final WriterRetryExecutor writerRetryExecutor;
    /** 规则检查阶段 */
    private final RuleCheckStage ruleCheckStage;
    /** 流安全门禁 */
    private final StreamSafetyGate streamSafetyGate;
    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 上下文装配服务 */
    private final ContextAssemblyService contextAssemblyService;
    /** 流水线调度器 */
    private final Scheduler pipelineScheduler;
    /** dual草稿超时 */
    private final Duration dualDraftTimeout;
    /** 写作节点 */
    private final String writingNode;
    /** 精确已拒绝轮次 */
    private final int preciseRejectedRound;
    /** 精确Winner轮次 */
    private final int preciseWinnerRound;
    /** 默认值RAGTopK */
    private final int defaultRagTopK;
    /** 预算守卫 */
    private final BudgetGuard budgetGuard;
    /** 流水线功能 */
    private final PipelineFeatures pipelineFeatures;
    /** 成本账本服务 */
    private final CostLedgerService costLedgerService;

    public ModeOrchestrator(WriterAgent writerAgent, WriterCriticLoop writerCriticLoop,
                            PlanningStage planningStage, PolishStage polishStage, FinalizeGate finalizeGate,
                            LedgerSettler ledgerSettler, StageArtifactStore artifactStore,
                            WriterRetryExecutor writerRetryExecutor, RuleCheckStage ruleCheckStage,
                            StreamSafetyGate streamSafetyGate, CreationTaskService creationTaskService,
                            ContextAssemblyService contextAssemblyService, Scheduler pipelineScheduler,
                            Duration dualDraftTimeout, String writingNode,
                            int preciseRejectedRound, int preciseWinnerRound, int defaultRagTopK,
                            BudgetGuard budgetGuard, PipelineFeatures pipelineFeatures,
                            CostLedgerService costLedgerService) {
        this.writerAgent = writerAgent;
        this.writerCriticLoop = writerCriticLoop;
        this.planningStage = planningStage;
        this.polishStage = polishStage;
        this.finalizeGate = finalizeGate;
        this.ledgerSettler = ledgerSettler;
        this.artifactStore = artifactStore;
        this.writerRetryExecutor = writerRetryExecutor;
        this.ruleCheckStage = ruleCheckStage;
        this.streamSafetyGate = streamSafetyGate;
        this.creationTaskService = creationTaskService;
        this.contextAssemblyService = contextAssemblyService;
        this.pipelineScheduler = pipelineScheduler;
        this.dualDraftTimeout = dualDraftTimeout;
        this.writingNode = writingNode;
        this.preciseRejectedRound = preciseRejectedRound;
        this.preciseWinnerRound = preciseWinnerRound;
        this.defaultRagTopK = defaultRagTopK;
        this.budgetGuard = budgetGuard;
        this.pipelineFeatures = pipelineFeatures;
        this.costLedgerService = costLedgerService;
    }

    /**
     * 状态机本体（Task 8 自 CreationPipelineService.executePipelineInternal 拆出）：
     * 特性快照一次性解析 → 预算守卫开章级会话 → 按 mode 分发 → 终态落账
     * （completeTask/failTask）→ 成本入账（成败均入账，故障静默）。返回是否成功。
     */
    public boolean execute(PipelineRequest request, Long taskId, ProgressEmitter emitter) {
        long startAt = System.currentTimeMillis();
        StageUsage usage = new StageUsage();
        // 运行时开关一次性解析（与落库快照同源）：后续各节点按此执行（v2.0 设计 7.1）
        Map<String, Boolean> features = pipelineFeatures.merged(request.getFeatures());
        // 预算守卫（M5-F1 三级链之首）：书级硬上限校验（超限拒绝启动）+ 章级会话打开。
        // 守卫不可关闭（TC-30 契约）：预算数值可配，降级语义是代码常量；
        // 书级超限由状态机 catch 转 failTask（未完成报告随 error 转人工），与 L4 止损同一路径
        boolean success = false;
        try {
            ChapterBudget budget = budgetGuard.openChapterBudget(request, usage, startAt);
            // 协作式取消：提交与首阶段之间的窗口（PENDING 已被认领、尚未开写）
            TaskCancellation.check(creationTaskService, taskId);
            PipelineOutcome outcome = switch (request.getMode()) {
                case FAST -> runFast(request, taskId, emitter, usage, features);
                case STANDARD -> runStandard(request, taskId, emitter, usage, features, budget);
                case REFINED -> runRefined(request, taskId, emitter, usage, features, budget);
                case PRECISE -> runPrecise(request, taskId, emitter, usage, features, budget);
            };
            usage.setElapsedMs(System.currentTimeMillis() - startAt);
            creationTaskService.completeTask(taskId, outcome.degraded(),
                    Math.toIntExact(Math.min(Integer.MAX_VALUE, usage.getTotalTokens())), usage.getElapsedMs(),
                    outcome.result());
            emitter.flushContent();
            emitter.emitStage(StageEvent.completed(outcome.degraded(), usage, taskId));
            success = true;
        } catch (CreationCancelledException e) {
            // 用户主动取消：落 CANCELLED 终态（保留已产生的阶段产物）；与失败区分，成本仍照常入账
            log.info("任务已按用户请求取消: taskId={}, mode={}", taskId, request.getMode());
            emitter.flushContent();
            emitter.emitStage(StageEvent.failed(e.getMessage()));
            creationTaskService.cancelTask(taskId, e.getMessage());
        } catch (Exception e) {
            log.error("管道执行失败: taskId={}, mode={}", taskId, request.getMode(), e);
            emitter.flushContent();
            emitter.emitStage(StageEvent.failed(e.getMessage()));
            creationTaskService.failTask(taskId, e.getMessage());
        }
        // M5-F4 成本入账（成功/失败均入账——已烧掉的 token 不因任务失败消失）：
        // 从阶段产物派生（stage→Agent→model 映射确定），幂等可重算，服务缺位/故障静默
        if (costLedgerService != null) {
            try {
                costLedgerService.ledgerRun(taskId, request.getMode().name(),
                        request.getBookId(), request.getChapterId(), request.getModelRef());
            } catch (Exception e) {
                log.debug("成本入账异常（忽略，服务层已静默兜底）: taskId={}, {}", taskId, e.getMessage());
            }
        }
        emitter.complete();
        return success;
    }

    /** FAST 单写链路（features 为合并后开关快照，partialResume 据此透传首写） */
    public PipelineOutcome runFast(PipelineRequest request, Long taskId, ProgressEmitter emitter, StageUsage usage,
                                   Map<String, Boolean> features) {
        final int total = 1;
        emitter.emitStage(StageEvent.started(StageCode.WRITING, 1, total));
        creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
        WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, null);
        WriterAgent.WriteResult result = writerCriticLoop.writeFirstDraft(request, taskId, emitter, writerContext, features);
        // 定稿前安全 gate（M4-E3）：命中则修复式改写，改写稿整体重置客户端缓冲后重发
        GatedDraft gated = finalizeGate.gateBeforeFinalize(request, taskId, null, result.text());
        if (gated.repaired()) {
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
            emitter.emitContent(gated.text());
        }
        artifactStore.saveArtifact(taskId, StageCode.WRITING, 1, Map.of("text", gated.text()), result.tokens());
        usage.addTokens(result.tokens());
        usage.setStages(usage.getStages() + 1);
        ledgerSettler.settlePlotLedger(request, gated.text());
        ledgerSettler.settleProposals(request, taskId, writingNode);
        return gated.selected(StageCode.WRITING, 1, null, false);
    }

    /** 运行Standard */
    public PipelineOutcome runStandard(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                       StageUsage usage, Map<String, Boolean> features, ChapterBudget budget) {
        DraftOutcome outcome = writerCriticLoop.runWriterCriticLoop(request, taskId, emitter, usage, null, 1, 2, features, budget);
        // 定稿前安全 gate（M4-E3）
        GatedDraft gated = finalizeGate.gateBeforeFinalize(request, taskId, null, outcome.draft());
        if (gated.repaired()) {
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, Math.max(1, outcome.adoptedRound())));
            emitter.emitContent(gated.text());
        }
        ledgerSettler.settlePlotLedger(request, gated.text());
        ledgerSettler.settleProposals(request, taskId, writingNode);
        return gated.selected(StageCode.WRITING, outcome.adoptedRound(), outcome.review(),
                outcome.degraded() || (budget != null && budget.degraded()));
    }

    /** 运行Refined */
    public PipelineOutcome runRefined(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                      StageUsage usage, Map<String, Boolean> features, ChapterBudget budget) {
        final int total = 4; // PLANNING + WRITING + CRITIC + POLISHING
        // —— Planner（序号 1）——
        PlanOutcome plan = planningStage.runPlanning(request, taskId, emitter, usage, total, features);
        return runRefinedWithPlan(request, taskId, emitter, usage, features, budget, plan, total);
    }

    /** REFINED 主干（已持有 Planner 产物；PRECISE 预算降级复用此路径且不重跑 Planner） */
    public PipelineOutcome runRefinedWithPlan(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                              StageUsage usage, Map<String, Boolean> features, ChapterBudget budget,
                                              PlanOutcome plan, int total) {
        // —— Writer -> Critic 闭环（Writer 序号 2，Critic 序号 3）——
        DraftOutcome outcome = writerCriticLoop.runWriterCriticLoop(request, taskId, emitter, usage, plan.outline(), 2, total, features, budget);

        // —— 伏笔记账 + Polisher（序号 4）——
        ledgerSettler.settleLedger(request, taskId, plan.outline(), outcome.draft(), writingNode);
        // 先求值再或：|| 短路会跳过 Polisher（Planner 降级时正文已写出，润色仍需执行）
        PipelineOutcome selected = polishStage.runPolishing(request, taskId, emitter, usage, plan.outline(), outcome, budget);
        // 预算降级（L3 跳 Critic/Polisher、L1 关 best-of 等）合并冒泡
        boolean budgetDegraded = budget != null && budget.degraded();
        return selected.withDegradation(plan.degraded() || outcome.degraded() || budgetDegraded);
    }

    /** 运行精确 */
    public PipelineOutcome runPrecise(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                      StageUsage usage, Map<String, Boolean> features, ChapterBudget budget) {
        final int total = 4;
        boolean degraded = false;

        // —— Planner（序号 1）——
        PlanOutcome plan = planningStage.runPlanning(request, taskId, emitter, usage, total, features);
        degraded = degraded || plan.degraded();

        // L1+ 预警：关 best-of（设计 5.4）——PRECISE 降级为 REFINED 单稿链路。
        // 检查点在 Planner 之后：预算感知需要已发生的消耗（入口时 usage 恒 0 判不出档位）。
        // 双稿是成本最贵的档位，预算紧张时第一个让路；安全防线与规则校验不受影响（它们本就在两条链路上等价存在）
        if (budget != null && budget.level().atLeast(BudgetLevel.L1)) {
            log.warn("预算预警（L1+）：PRECISE 关闭 best-of，降级为 REFINED 单稿链路: taskId={}", taskId);
            budget.markDegraded();
            // 复用 REFINED 主干（已持有 Planner 产物，不再重复规划——降级路径不烧预算）
            return runRefinedWithPlan(request, taskId, emitter, usage, features, budget, plan, total);
        }

        // —— 并行双稿（N=2：标准稿流式转发，变体稿静默聚合）——
        // 用户取消：阶段边界协作中止
        TaskCancellation.check(creationTaskService, taskId);
        // 预算止损（L4）：双稿是成本最贵的路径，开写前先拦（已完成 Planner 产物保留落库）
        BudgetGuard.guardForGeneration(budget, taskId, "PRECISE 双稿");
        emitter.emitStage(StageEvent.started(StageCode.WRITING, 2, total));
        creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
        WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, plan.outline());
        BudgetGuard.applyBudgetRagLimit(writerContext, budget, defaultRagTopK);

        // 双稿都过 STREAM 层（M4-E2）：A 稿边写边发，B 稿静默聚合——
        // 若胜出的是 B 稿，其正文同样要"先拦后发"（否则择优回退的整稿重发就是绕过点）
        StreamGuard guardA = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
        StreamGuard guardB = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
        Consumer<String> sinkA = guardA == null ? emitter::emitContent : guardA.guarded(emitter::emitContent);
        Consumer<String> silent = chunk -> { };
        Consumer<String> sinkB = guardB == null ? silent : guardB.guarded(silent);
        // 每稿独立物化结果：单稿失败不连坐另一稿（避免"一稿成功一稿失败 → 整组失败丢弃成功稿重跑"）
        Mono<DraftAttempt> draftA = Mono.fromCallable(() -> {
                    WriterAgent.WriteResult result = writerAgent.writeVariant(writerContext, 1, sinkA);
                    if (guardA != null) {
                        guardA.flush(emitter::emitContent); // 跨包窗口的尾巴补齐
                    }
                    return new DraftAttempt(result, null);
                })
                .onErrorResume(e -> Mono.just(new DraftAttempt(null, e)))
                .subscribeOn(pipelineScheduler);
        Mono<DraftAttempt> draftB = Mono.fromCallable(() -> {
                    WriterAgent.WriteResult result = writerAgent.writeVariant(writerContext, 2, sinkB);
                    if (guardB != null) {
                        guardB.flush(silent);
                    }
                    return new DraftAttempt(result, null);
                })
                .onErrorResume(e -> Mono.just(new DraftAttempt(null, e)))
                .subscribeOn(pipelineScheduler);
        DraftAttempt attemptA = null;
        DraftAttempt attemptB = null;
        try {
            var drafts = Objects.requireNonNull(
                    Mono.zip(draftA, draftB).block(dualDraftTimeout), "并行双稿生成失败");
            attemptA = drafts.getT1();
            attemptB = drafts.getT2();
        } catch (Exception e) {
            // 外层失败（超时/调度异常）：两稿均视为失败，走下方单稿降级
            attemptA = new DraftAttempt(null, e);
        }
        Throwable failA = attemptA == null ? null : attemptA.error();
        Throwable failB = attemptB == null ? null : attemptB.error();
        WriterAgent.WriteResult resultA = attemptA != null && attemptA.ok() ? attemptA.result() : null;
        WriterAgent.WriteResult resultB = attemptB != null && attemptB.ok() ? attemptB.result() : null;
        boolean streamHit = isStreamHit(failA) || isStreamHit(failB);
        if (streamHit || (resultA == null && resultB == null)) {
            // 双稿均失败（或命中流式安全拦截）：降级为单稿（标准稿重试机制走 writeWithRetry）。
            // 失败前标准稿可能已流式外发部分内容：先 REVISION 重置客户端内容缓冲再走单稿，避免拼接污染
            // 命中类失败（M4-E2）同样走这条降级路：单稿链路自带"命中即断 + 截断重生成 + 失败即失败"，
            // 因此这里不重复落 STREAM 账（避免同一次拦截被计两次、污染拦截率）。
            if (streamHit) {
                StreamSensitiveHitException hit = failA instanceof StreamSensitiveHitException h ? h
                        : (StreamSensitiveHitException) failB;
                log.warn("并行双稿流式命中，降级为单稿重生成: hits={}", FinalDraftGate.describe(hit.hits()));
            }
            String cause = failA != null ? failA.getMessage() : (failB != null ? failB.getMessage() : "未知原因");
            log.warn("并行双稿失败，降级为单稿: {}", cause);
            degraded = true;
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
            WriterAgent.WriteResult single = writerRetryExecutor.writeWithRetry(writerContext, emitter, null, null,
                    null, null, WriterCriticLoop.resumeOptions(features));
            resultA = single;
            resultB = null;
        } else if (resultA == null || resultB == null) {
            // 单稿幸存：直接使用幸存稿继续评审，不重写（已成功的稿子不浪费，degraded 标记双稿未完整执行）
            degraded = true;
            Throwable lost = resultA != null ? failB : failA;
            log.warn("并行双稿仅一稿成功，沿用成功稿继续（不重写）: taskId={}, survivor={}, lost={}",
                    taskId, resultA != null ? "A" : "B", lost == null ? "null" : lost.getMessage());
        }

        // —— 双 Critic 择优 ——
        // 预算止损（L4）：超限后连择优评审的钱也不花（A/B 稿正文均已在 artifact，转人工比对）；
        // 预算触顶（L3）：跳过择优评审（与单稿链路同语义：Critic 让路，规则与安全保留）
        BudgetGuard.guardForGeneration(budget, taskId, "PRECISE 择优评审");
        emitter.emitStage(StageEvent.started(StageCode.CRITIC, 3, total));
        creationTaskService.advanceStage(taskId, StageCode.CRITIC.name());
        if (resultA != null) {
            artifactStore.saveArtifact(taskId, StageCode.WRITING, 1, Map.of("text", resultA.text(), "variant", 1), resultA.tokens());
            usage.addTokens(resultA.tokens());
        }
        if (resultB != null) {
            artifactStore.saveArtifact(taskId, StageCode.WRITING, preciseRejectedRound,
                    Map.of("text", resultB.text(), "variant", 2, "note", "precise-variant-2"), resultB.tokens());
            usage.addTokens(resultB.tokens());
        }
        usage.setStages(usage.getStages() + 1);

        CriticAgent.ReviewResult reviewA = null;
        CriticAgent.ReviewResult reviewB = null;
        boolean budgetL3 = budget != null && budget.level().atLeast(BudgetLevel.L3);
        if (budgetL3) {
            log.warn("预算触顶（L3）：PRECISE 跳过双 Critic 择优，保序取 A 稿: taskId={}", taskId);
            budget.markDegraded();
            if (resultA != null) {
                reviewA = ReviewDecisions.degradedPassReview("预算触顶 L3：跳过择优评审，采用 A 稿");
            } else if (resultB != null) {
                reviewB = ReviewDecisions.degradedPassReview("预算触顶 L3：跳过择优评审，采用 B 稿");
            }
        } else if (resultA != null && resultB != null) {
            // 两稿评审互不依赖：并行执行（省一个 Critic 全程时延）；
            // 评审失败各自降级为"通过"，不拖累另一份
            var reviews = reviewBothInParallel(request, taskId, emitter, plan.outline(), resultA.text(), resultB.text());
            reviewA = reviews.getT1();
            reviewB = reviews.getT2();
        } else if (resultA != null) {
            reviewA = writerCriticLoop.reviewDraft(request, taskId, emitter, "CRITIC:A", resultA.text(), plan.outline(), false);
        } else if (resultB != null) {
            reviewB = writerCriticLoop.reviewDraft(request, taskId, emitter, "CRITIC:B", resultB.text(), plan.outline(), false);
        }

        // ADR-6（v2.0 M3-D2，评审 N1 必改）：convergenceGuard 开启时选优用成对比较（同批评审消除跨调用绝对分漂移），
        // 关闭时保持现状绝对分比较（TIE 取 A 避免抖动）；绝对分仅继续作为通过的门槛判定
        boolean bWins = false;
        if (resultB != null && reviewB != null) {
            if (resultA == null) {
                // 仅 B 稿幸存：无比较基准，直接用 B
                bWins = true;
            } else if (Boolean.TRUE.equals(features.get("convergenceGuard"))) {
                CriticAgent.CompareResult verdict =
                        writerCriticLoop.compareDrafts(request, usage, plan.outline(), resultA.text(), resultB.text());
                bWins = verdict.bWins();
                artifactStore.saveArtifact(taskId, StageCode.CRITIC, 1,
                        Map.of("pairwise", List.of("A", "B"), "winner", verdict.winner(), "reason", verdict.reason()),
                        verdict.tokens());
            } else {
                bWins = ReviewDecisions.scoreOf(reviewB.report()) > ReviewDecisions.scoreOf(reviewA.report());
            }
        }
        if (reviewB == null) {
            // B 稿未评审（单稿降级或预算触顶）：无比较基准，保守取 A 稿（与 TIE 保守语义一致）
            bWins = false;
        }
        String selectedDraft = (bWins ? resultB : resultA).text();
        CriticAgent.ReviewResult selectedReview = bWins ? reviewB : reviewA;
        artifactStore.saveArtifact(taskId, StageCode.CRITIC, 1, selectedReview.report(), selectedReview.tokens());
        // 采纳结果落账：双稿对比接口按此判定甲乙稿谁被采用（不依赖 convergenceGuard 开关）
        artifactStore.saveArtifact(taskId, StageCode.CRITIC, preciseWinnerRound, Map.of(
                "winner", bWins ? "B" : "A",
                "variant", bWins ? 2 : 1,
                "adoptedRound", 1,
                "rolledBack", false,
                "budgetExhausted", resultB == null,
                "unmet", selectedReview.report() == null || !selectedReview.report().isApproved()), 0);
        // 墨评只在采纳稿确定后下发一次（双稿评审两遍，前端只应看到被采纳那份）
        if (selectedReview.report() != null) {
            emitter.emitStage(StageEvent.review(selectedReview.report()));
        }
        usage.addTokens(selectedReview.tokens());
        usage.setStages(usage.getStages() + 1);
        if (bWins) {
            // 变体稿胜出：前端按 REVISION 语义重置内容缓冲
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
            emitter.emitContent(selectedDraft);
        }

        // —— 择优后照常进入重写回路（最优稿仍有 HIGH 问题时）——
        // N5 规则校验并入胜稿评审报告（P6：硬校验不因择优而缺席）
        CriticAgent.ReviewResult selectedWithRules =
                ruleCheckStage.reviewWithRules(request, taskId, selectedDraft, plan.outline(), selectedReview, features);
        long selectedWriteTokens = (bWins ? resultB : resultA).tokens();
        DraftOutcome outcome = writerCriticLoop.rewriteLoop(request, taskId, emitter, usage, plan.outline(),
                writerContext, selectedDraft, selectedWithRules.report(), 2, total, features, selectedWriteTokens, budget);

        // —— 伏笔记账 + Polisher（序号 4）——
        ledgerSettler.settleLedger(request, taskId, plan.outline(), outcome.draft(), writingNode);
        // 先求值再或：|| 短路会跳过 Polisher（Planner/双稿降级时正文已写出，润色仍需执行）
        PipelineOutcome selected = polishStage.runPolishing(request, taskId, emitter, usage, plan.outline(), outcome, budget);
        boolean budgetDegraded = budget != null && budget.degraded();
        return selected.withDegradation(degraded || outcome.degraded() || budgetDegraded);
    }

    /** PRECISE 双稿单稿尝试结果（独立容错物化：成功携带 WriteResult，失败携带异常） */
    private record DraftAttempt(WriterAgent.WriteResult result, Throwable error) {
        /** ok */
        boolean ok() {
            return result != null;
        }
    }

    /** 判断是否流Hit */
    private static boolean isStreamHit(Throwable error) {
        return error instanceof StreamSensitiveHitException;
    }

    /** 单稿评审（异常降级为通过——与 Critic 故障降级同语义，绝不拖累另一稿） */
    private Mono<CriticAgent.ReviewResult> reviewVariant(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                                         String nodeId, String draft, ChapterOutline outline) {
        return Mono.fromCallable(() -> writerCriticLoop.reviewDraft(request, taskId, emitter, nodeId, draft, outline, false))
                .onErrorResume(e -> {
                    log.warn("PRECISE 择优评审异常（降级视为通过）: taskId={}, node={}, error={}",
                            taskId, nodeId, e.getMessage());
                    return Mono.just(ReviewDecisions.degradedPassReview(
                            "Critic 调用失败降级：视为通过（" + e.getMessage() + "）"));
                })
                .subscribeOn(pipelineScheduler);
    }

    /**
     * 双稿评审并行执行（两稿互不依赖，省一个 Critic 全程时延）。
     * 任一失败各自降级为"通过"；外层超时同样双双降级（选优按绝对分/保序 A 稿）。
     */
    private reactor.util.function.Tuple2<CriticAgent.ReviewResult, CriticAgent.ReviewResult> reviewBothInParallel(
            PipelineRequest request, Long taskId, ProgressEmitter emitter, ChapterOutline outline,
            String textA, String textB) {
        Mono<CriticAgent.ReviewResult> mA = reviewVariant(request, taskId, emitter, "CRITIC:A", textA, outline);
        Mono<CriticAgent.ReviewResult> mB = reviewVariant(request, taskId, emitter, "CRITIC:B", textB, outline);
        try {
            var pair = Mono.zip(mA, mB).block(dualDraftTimeout);
            if (pair != null) {
                return pair;
            }
        } catch (Exception e) {
            log.warn("PRECISE 并行评审失败（双双降级视为通过）: taskId={}, error={}", taskId, e.getMessage());
        }
        CriticAgent.ReviewResult degraded = ReviewDecisions.degradedPassReview("Critic 调用失败降级：视为通过");
        return reactor.util.function.Tuples.of(degraded, degraded);
    }
}
