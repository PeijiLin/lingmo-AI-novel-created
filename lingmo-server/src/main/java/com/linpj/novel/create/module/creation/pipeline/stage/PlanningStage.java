package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.PlannerAgent;
import com.linpj.novel.create.module.creation.agent.PlannerL2Gateway;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateSession;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.TaskCancellation;

/**
 * 规划阶段簇（Task 8 自 CreationPipelineService 拆出）：候选规划（检查点恢复优先、
 * 失败降级章节卡直写）与主链路规划（断点续跑三重判定、预览不落账本、空大纲降级、
 * 成功旁路落账）共用同一阶段类；细纲预审经回调留在服务类（依赖规则执行簇）。
 * L2 分发（planDraft）随迁：L2 故障安全网回 L1，语义逐字不变。
 */
public final class PlanningStage {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(PlanningStage.class);

    /** 细纲预审回调：由服务类注入既有 runOutlineRuleCheck（规则执行簇留在服务类）。 */
    @FunctionalInterface
    public interface OutlineRuleCheck {
        /** 运行 */
        void run(PipelineRequest request, Long taskId, ChapterOutline outline, Map<String, Boolean> features);
    }

    /** 规划器智能体 */
    private final PlannerAgent plannerAgent;
    /** 规划器L2网关 */
    private final PlannerL2Gateway plannerL2Gateway;
    /** 自治配置属性 */
    private final AutonomyProperties autonomyProperties;
    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 检查点服务 */
    private final NodeCheckpointService checkpointService;
    /** 大纲存储服务 */
    private final ChapterOutlineStoreService outlineStoreService;
    /** 上下文装配服务 */
    private final ContextAssemblyService contextAssemblyService;
    /** 产物存储 */
    private final StageArtifactStore artifactStore;
    /** 检查点存储 */
    private final CandidateCheckpointStore checkpointStore;
    /** 计划制定节点 */
    private final String planningNode;
    /** 大纲规则检查 */
    private final OutlineRuleCheck outlineRuleCheck;

    public PlanningStage(PlannerAgent plannerAgent, PlannerL2Gateway plannerL2Gateway,
                         AutonomyProperties autonomyProperties, CreationTaskService creationTaskService,
                         NodeCheckpointService checkpointService, ChapterOutlineStoreService outlineStoreService,
                         ContextAssemblyService contextAssemblyService, StageArtifactStore artifactStore,
                         CandidateCheckpointStore checkpointStore, String planningNode,
                         OutlineRuleCheck outlineRuleCheck) {
        this.plannerAgent = plannerAgent;
        this.plannerL2Gateway = plannerL2Gateway;
        this.autonomyProperties = autonomyProperties;
        this.creationTaskService = creationTaskService;
        this.checkpointService = checkpointService;
        this.outlineStoreService = outlineStoreService;
        this.contextAssemblyService = contextAssemblyService;
        this.artifactStore = artifactStore;
        this.checkpointStore = checkpointStore;
        this.planningNode = planningNode;
        this.outlineRuleCheck = outlineRuleCheck;
    }

    /** 计划候选大纲 */
    public ChapterOutline planCandidateOutline(BookCreationSnapshot snapshot, ChapterOutline cardOutline,
                                               CandidateSession candidate, StageUsage usage, ChapterBudget budget, long taskId) {
        TaskCancellation.check(creationTaskService, taskId); // 用户取消：阶段边界协作中止
        String inputHash = CandidateCheckpointStore.planningInputHash(snapshot.request());
        var saved = candidate.journal.recover(StageCode.PLANNING, 1, inputHash);
        ChapterOutline planned = null;
        if (saved != null) {
            try {
                planned = JsonUtil.fromJson(saved.artifact(), ChapterOutline.class);
            } catch (RuntimeException ignored) {
                planned = null;
            }
        }
        if (planned == null) {
            BudgetGuard.guardForGeneration(budget, taskId, "候选规划");
            PlannerAgent.PlanResult result;
            var plannerContext = snapshot.plannerContext();
            plannerContext.setModelRef(candidate.modelRef);
            if (snapshot.request() != null && snapshot.request().getAuthorDirective() != null
                    && !snapshot.request().getAuthorDirective().isBlank()) {
                plannerContext.setAuthorDirective(snapshot.request().getAuthorDirective());
            }
            try {
                result = candidate.journal.model("PLANNING:1:" + inputHash,
                        () -> plannerAgent.plan(plannerContext));
            } catch (BookModelFailure | BookLeaseLost | DataAccessException
                     | com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes.WaitingAuthorException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("候选 Planner 失败，降级为章节卡大纲直写: {}", e.getMessage());
                return cardOutline;
            }
            if (result == null || result.outline() == null) {
                return cardOutline;
            }
            planned = result.outline();
            StageArtifactStore.saveManifestToJournal(candidate.journal, 1, plannerContext.getPromptManifest());
            candidate.journal.write(StageCode.PLANNING, 1, planned, result.tokens(),
                    JsonUtil.toJson(planned), inputHash);
            usage.addTokens(result.tokens());
            usage.setStages(usage.getStages() + 1);
        }
        if (planned.getScenes() == null || planned.getScenes().isEmpty()) {
            return cardOutline;
        }
        cardOutline.setScenes(planned.getScenes());
        return cardOutline;
    }

    /** 运行计划制定 */
    public PlanOutcome runPlanning(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                   StageUsage usage, int total, Map<String, Boolean> features) {
        TaskCancellation.check(creationTaskService, taskId); // 用户取消：阶段边界协作中止
        emitter.emitStage(StageEvent.started(StageCode.PLANNING, 1, total));
        creationTaskService.advanceStage(taskId, StageCode.PLANNING.name());
        // F2 断点续跑（M5-F2）：同任务同输入的 PLANNING 已成功 → 恢复产物不重跑（零重复计费）。
        // 复用条件三重判定：checkpoint 存在 + 输入哈希一致（作者指令未变）+ 产物本体仍在（outline 账本可查）
        if (!request.isPreview() && checkpointService != null && request.getChapterId() != null
                && checkpointService.isResumable(taskId, planningNode, CandidateCheckpointStore.planningInputHash(request))) {
            ChapterOutline resumed = outlineStoreService.loadLatest(
                    request.getBookId(), request.getChapterId());
            if (resumed != null) {
                log.info("断点续跑：恢复 PLANNING 产物（不重跑 Planner，零重复计费）: taskId={}", taskId);
                return new PlanOutcome(resumed, false);
            }
            // 产物本体丢失（outline 账本被清理）：回退正常执行——宁可重做不可中途废
        }
        try {
            PlannerContext plannerContext = contextAssemblyService.assemblePlannerContext(request);
            if (request.getAuthorDirective() != null && !request.getAuthorDirective().isBlank()) {
                plannerContext.setAuthorDirective(request.getAuthorDirective());
            }
            PlannerAgent.PlanResult planResult = planDraft(request, taskId, plannerContext);
            if (plannerContext.getPromptManifest() != null && artifactStore != null) {
                artifactStore.saveManifest(taskId, "planner", 1, plannerContext.getPromptManifest());
            }
            ChapterOutline outline = planResult.outline();
            usage.addTokens(planResult.tokens());
            usage.setStages(usage.getStages() + 1);
            if (outline == null) {
                // 结构化解析返回空（未抛异常）：等同 Planner 降级，Writer 直接消费用户输入
                log.warn("Planner 返回空大纲，降级为直接续写: bookId={}", request.getBookId());
                return new PlanOutcome(null, true);
            }
            // 预览只留 artifact（供 /pipeline/task/{id}/outline 读取），不写大纲正典账本
            if (!request.isPreview()) {
                outlineStoreService.saveOutline(request.getBookId(), request.getChapterId(), outline);
            }
            artifactStore.saveArtifact(taskId, StageCode.PLANNING, 1, outline, planResult.tokens());
            // N3 细纲预审（v2.0 设计 5.1）：仅记录与落档，阻塞决策待人审卡点（B4/M3）
            outlineRuleCheck.run(request, taskId, outline, features);
            // F2：节点成功旁路落账（同输入续跑的复用凭证；失败静默不阻管道）
            checkpointStore.markNodeSucceeded(taskId, planningNode, CandidateCheckpointStore.planningInputHash(request), planResult.tokens(), null);
            return new PlanOutcome(outline, false);
        } catch (Exception e) {
            log.warn("Planner 失败，降级为直接续写: {}", e.getMessage());
            return new PlanOutcome(null, true);
        }
    }

    /**
     * Planner 执行（自主性改造 R2b：L2/L1 单点分发）。
     *
     * L2 分支（autonomy.enabled + 矩阵命中）：PlannerL2Gateway 有界循环
     *（大纲草案→rulecheck_run 验可行性→修订→收口）；L2 故障/返空走安全网回 L1
     *（现有降级链：Planner 失败→直接续写——上游 try-catch 语义保留）。
     */
    private PlannerAgent.PlanResult planDraft(PipelineRequest request, Long taskId,
                                              PlannerContext plannerContext) {
        if (autonomyProperties != null && plannerL2Gateway != null && taskId != null
                && autonomyProperties.isL2(request.getMode(), AutonomyProperties.NODE_PLANNER,
                request.getAutonomyOverrides())) {
            try {
                PlannerAgent.PlanResult result = plannerL2Gateway.plan(
                        request, plannerContext, taskId, planningNode, null);
                if (result != null && result.outline() != null) {
                    return result;
                }
                log.warn("Planner L2 返回空（安全网回 L1）: taskId={}", taskId);
            } catch (Exception e) {
                log.warn("Planner L2 网关异常（安全网回 L1）: taskId={}, error={}", taskId, e.getMessage());
            }
        }
        return plannerAgent.plan(plannerContext);
    }
}
