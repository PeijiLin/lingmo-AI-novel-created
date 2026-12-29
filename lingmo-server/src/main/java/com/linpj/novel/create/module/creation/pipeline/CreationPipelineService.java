package com.linpj.novel.create.module.creation.pipeline;

import java.util.Objects;
import java.util.function.Supplier;
import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PlannerAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import io.micrometer.core.instrument.MeterRegistry;
import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.common.config.properties.PipelineFeatures;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetGuard;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateGate;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidatePolisher;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateReviewer;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateRoundRunner;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateSession;
import com.linpj.novel.create.module.creation.pipeline.budget.ChapterBudget;
import com.linpj.novel.create.module.creation.pipeline.candidate.FinalizeGate;
import com.linpj.novel.create.module.creation.pipeline.candidate.LedgerSettler;
import com.linpj.novel.create.module.creation.pipeline.stage.PlanningStage;
import com.linpj.novel.create.module.creation.pipeline.stage.PolishStage;
import com.linpj.novel.create.module.creation.pipeline.stage.RuleCheckStage;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterCriticLoop;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;

/**
 * 创作管道编排器（设计第四节）
 *
 * 核心原则：
 * - 控制权在业务侧：拓扑、阶段顺序、重试轮数由代码决定，LLM 只负责生成
 * - 模式 → 管道定义（代码即拓扑，不搞 YAML/DB 配置化）：
 *     FAST      [Writer]
 *     STANDARD  [Writer -> Critic(+重写回路, max N 轮)]
 *     REFINED   [Planner -> Writer -> Critic(回路) -> Polisher(+复核)]
 *     PRECISE   REFINED + Writer 并行双稿择优（设计 11.2：Spring AI 原生并发，不引 graph-core）
 * - 同步模式：状态机在内存中跑完一次请求；阶段产物实时落库，异常中断后产物仍在
 * - 失败策略（设计 4.4）：
 *     Planner 失败  降级：跳过大纲，Writer 直接消费用户输入，事件标记 degraded
 *     Writer 失败   重试 1 次；再失败则管道失败（FAILED 事件，已产生产物保留）
 *     Critic 失败   降级：视为通过（宁可放过不可改错）并标记 degraded
 *     Polisher 失败 降级：采用润色前原稿
 * - 伏笔记账（设计 5.3）：Planner 声明的 PLANT/RESOLVE 在终稿采纳后入账；
 *   正文内联 <!--plot:--> 标记（大纲外新伏笔）一并入账——意图内记账，防"写了没人记"。
 *
 * @author HL
 */
@Service
public class CreationPipelineService {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(CreationPipelineService.class);

    /** 管道执行调度器：命令式状态机跑在弹性线程池，不占用请求线程 */
    private static final Scheduler PIPELINE_SCHEDULER = Schedulers.boundedElastic();

    /** 润色复核产物的 artifact 轮次标记（区别于重写回路的 1..N） */
    private static final int POLISH_VERIFY_ROUND = 99;

    /** PRECISE 落选稿的 artifact 轮次标记 */
    private static final int PRECISE_REJECTED_ROUND = 98;

    /** 规则校验结果的 artifact 轮次标记（N3/N5，区别于 Critic 评审轮次） */
    private static final int RULE_CHECK_ROUND = 97;

    /** 终稿采纳记录的 artifact 轮次标记（M3-D1：采纳轮次/回滚/未达标落账，区别于上述两类） */
    private static final int ADOPTED_ROUND = 96;

    /** 定稿前安全 gate 的 artifact 轮次标记（M4-E3：命中/修复/人审队列留档） */
    private static final int POST_GATE_ROUND = 95;

    /** PRECISE 择优结果的 artifact 轮次标记（A/B 谁被采纳，供双稿对比接口判定；区别于通用 ADOPTED_ROUND） */
    private static final int PRECISE_WINNER_ROUND = 94;

    /** 修订循环预算比（M3-D3：修订累计 token 超首写 40% 强制出循环；S10 校准前的相对口径） */
    private static final double REVISION_BUDGET_RATIO = 0.40;

    /** RAG 默认召回数（Spring AI VectorStoreDocumentRetriever 默认值；M5-F1 L1 档减半的基数） */
    static final int DEFAULT_RAG_TOP_K = 4;

    // 节点标识（M5-F2 checkpoint：阶段:轮次命名空间；PRECISE 双稿/择优节点下一批扩展）
    private static final String NODE_PLANNING = "PLANNING";
    /** NODEWRITINGR1 */
    private static final String NODE_WRITING_R1 = "WRITING:1";
    /** NODECRITICR1 */
    private static final String NODE_CRITIC_R1 = "CRITIC:1";
    /** NODEPOLISHING */
    private static final String NODE_POLISHING = "POLISHING:1";

    /** PRECISE 双稿总超时（两稿并行，对齐单稿 Writer 180s） */
    private static final Duration DUAL_DRAFT_TIMEOUT = Duration.ofSeconds(180);

    /** 确定性规则校验器（候选入口运行前安全自检：规则校验缺位时拒绝执行） */
    private final RuleChecker ruleChecker;
    /** 终稿安全 gate（候选入口运行前安全自检共用） */
    private final FinalDraftGate finalDraftGate;
    /** 流式安全 gate（候选入口运行前安全自检共用） */
    private final StreamSafetyGate streamSafetyGate;
    /** 预算守卫配置（M5-F1：不可关闭，仅数值可配——降级语义为代码常量） */
    private final PipelineBudgetProperties budgetProperties;
    /** 候选评审协作者（Task 8 第七簇：检查点恢复 + 模型评审 + 规则校验并入） */
    private final CandidateReviewer candidateReviewer;
    /** 候选安全关口协作者（Task 8 第八簇：POST 扫描/修复/人审拒绝 + 空稿拒绝） */
    private final CandidateGate candidateGate;
    /** 候选轮次编排协作者（Task 8 第十簇：重写回路 + PRECISE 双稿择优 + 预算分级） */
    private final CandidateRoundRunner candidateRoundRunner;
    /** 候选润色协作者（Task 8 第十一簇：润色→复核→回退语义） */
    private final CandidatePolisher candidatePolisher;
    /** 规划阶段协作者（Task 8 第十二簇：候选/主链路规划 + L2 分发；细纲预审经回调） */
    private final PlanningStage planningStage;
    /** 管道入口协作者（Task 8 第十八簇：三入口 + 可观测外膜 + 入参规范化） */
    private final PipelineEntry pipelineEntry;

    /** 指标注册表注入转发入口（可空安全：手工装配/单测无注册表时无操作） */
    @Autowired(required = false)
    public void setMeterRegistry(MeterRegistry meterRegistry) {
        if (pipelineEntry != null) {
            pipelineEntry.setMeterRegistry(meterRegistry);
        }
    }

    /** 用户自配模型快照服务转发（可空安全：未注入时入口保持平台默认路径） */
    @Autowired(required = false)
    public void setUserModelConfigService(com.linpj.novel.create.module.user.service.UserModelConfigService userModelConfigService) {
        if (pipelineEntry != null) {
            pipelineEntry.setUserModelConfigService(userModelConfigService);
        }
    }

    /** SSE 流配置转发（可空安全：未注入时入口用默认合并参数） */
    @Autowired(required = false)
    public void setSseStreamingProperties(com.linpj.novel.create.common.config.properties.SseStreamingProperties properties) {
        if (pipelineEntry != null) {
            pipelineEntry.setSseStreamingProperties(properties);
        }
    }
    /**
     * 生产装配（Spring 唯一注入点）：安全 gate + 流式拦截 + 预算守卫 + checkpoint + 成本账本 + 自主性矩阵 + Critic/Writer/Planner L2 网关。
     * 各阶段协作者在构造期组装完毕；仅候选入口与安全自检所需的依赖保留为字段，其余为局部变量。
     */
    @Autowired
    public CreationPipelineService(WriterAgent writerAgent,
                                     CriticAgent criticAgent,
                                     PlannerAgent plannerAgent,
                                     PolisherAgent polisherAgent,
                                     CreationTaskService creationTaskService,
                                     CreationStageArtifactMapper artifactMapper,
                                     ContextAssemblyService contextAssemblyService,
                                     PlotThreadService plotThreadService,
                                     ChapterOutlineStoreService outlineStoreService,
                                     CreationEventProducer creationEventProducer,
                                     PipelineFeatures pipelineFeatures,
                                     RuleChecker ruleChecker,
                                     RuleExemptionService ruleExemptionService,
                                     FinalDraftGate finalDraftGate,
                                     StreamSafetyGate streamSafetyGate,
                                     PipelineBudgetProperties budgetProperties,
                                     com.linpj.novel.create.module.worldstate.service.NodeCheckpointService checkpointService,
                                     com.linpj.novel.create.module.creation.service.CostLedgerService costLedgerService,
                                     AutonomyProperties autonomyProperties,
                                     com.linpj.novel.create.module.creation.agent.CriticL2Gateway criticL2Gateway,
                                     com.linpj.novel.create.module.creation.agent.WriterL2Gateway writerL2Gateway,
                                     com.linpj.novel.create.module.creation.agent.PlannerL2Gateway plannerL2Gateway,
                                     com.linpj.novel.create.module.worldstate.service.ProposalCommitGate proposalCommitGate) {
        this.ruleChecker = ruleChecker;
        this.finalDraftGate = finalDraftGate;
        this.streamSafetyGate = streamSafetyGate;
        this.budgetProperties = budgetProperties;

        StageArtifactStore artifactStore = new StageArtifactStore(artifactMapper);
        WriterRetryExecutor writerRetryExecutor = new WriterRetryExecutor(writerAgent, streamSafetyGate);
        BudgetGuard budgetGuard = new BudgetGuard(creationTaskService, budgetProperties);
        CandidateCheckpointStore checkpointStore = new CandidateCheckpointStore(checkpointService);
        this.candidateReviewer = new CandidateReviewer(criticAgent, ruleChecker, checkpointStore, RULE_CHECK_ROUND);
        // 断点续写候选链路读部署值（不读请求级覆盖，设计 5.6）
        boolean partialResume = pipelineFeatures != null && pipelineFeatures.isPartialResume();
        this.candidateGate = new CandidateGate(finalDraftGate, checkpointStore, writerRetryExecutor, POST_GATE_ROUND,
                writerAgent, partialResume);
        FinalizeGate finalizeGate = new FinalizeGate(finalDraftGate, writerAgent, contextAssemblyService, artifactStore, POST_GATE_ROUND);
        this.candidateRoundRunner = new CandidateRoundRunner(candidateGate, candidateReviewer, checkpointStore, writerAgent, PRECISE_REJECTED_ROUND, PRECISE_WINNER_ROUND, partialResume);
        this.candidatePolisher = new CandidatePolisher(polisherAgent, criticAgent, POLISH_VERIFY_ROUND);
        RuleCheckStage ruleCheckStage = new RuleCheckStage(ruleChecker, ruleExemptionService, artifactStore, RULE_CHECK_ROUND);
        this.planningStage = new PlanningStage(plannerAgent, plannerL2Gateway, autonomyProperties, creationTaskService,
                checkpointService, outlineStoreService, contextAssemblyService, artifactStore, checkpointStore,
                NODE_PLANNING, ruleCheckStage::runOutlineRuleCheck);
        WriterCriticLoop writerCriticLoop = new WriterCriticLoop(writerAgent, criticAgent, writerL2Gateway, criticL2Gateway,
                autonomyProperties, creationTaskService, contextAssemblyService, checkpointService, artifactStore,
                checkpointStore, writerRetryExecutor, ruleCheckStage,
                NODE_WRITING_R1, NODE_CRITIC_R1, REVISION_BUDGET_RATIO, ADOPTED_ROUND, DEFAULT_RAG_TOP_K);
        PolishStage polishStage = new PolishStage(polisherAgent, criticAgent, contextAssemblyService, creationTaskService,
                streamSafetyGate, artifactStore, checkpointStore, finalizeGate, POLISH_VERIFY_ROUND, NODE_POLISHING);
        LedgerSettler ledgerSettler = new LedgerSettler(plotThreadService, proposalCommitGate);
        ModeOrchestrator modeOrchestrator = new ModeOrchestrator(writerAgent, writerCriticLoop, planningStage, polishStage,
                finalizeGate, ledgerSettler, artifactStore, writerRetryExecutor, ruleCheckStage, streamSafetyGate,
                creationTaskService, contextAssemblyService, PIPELINE_SCHEDULER, DUAL_DRAFT_TIMEOUT,
                NODE_WRITING_R1, PRECISE_REJECTED_ROUND, PRECISE_WINNER_ROUND, DEFAULT_RAG_TOP_K,
                budgetGuard, pipelineFeatures, costLedgerService);
        this.pipelineEntry = new PipelineEntry(creationTaskService, creationEventProducer, modeOrchestrator,
                pipelineFeatures, autonomyProperties, PIPELINE_SCHEDULER, new PipelineMetrics(null));
    }

    // ------------------------------------------------------------------
    // 入口（Task 8 拆分后仅保留委托 + 候选入口；阶段协作均为构造期局部组装）
    // ------------------------------------------------------------------

    /** 同步 SSE 入口（委托 PipelineEntry）。 */
    public Flux<ServerSentEvent<String>> run(PipelineRequest request) {
        return pipelineEntry.run(request);
    }

    /** 异步提交入口（委托 PipelineEntry）。 */
    public Long submitAsyncTask(PipelineRequest request) {
        return pipelineEntry.submitAsyncTask(request);
    }

    /** 异步执行入口（委托 PipelineEntry）。 */
    public void runAsync(Long taskId, PipelineRequest request) {
        pipelineEntry.runAsync(taskId, request);
    }

    /** Internal entry point. The worker loads and verifies the persisted snapshot before invoking it. */
    public CandidateOutcome runCandidate(long taskId, BookCreationSnapshot snapshot, CandidateJournal journal) {
        return runCandidate(taskId, snapshot, journal, null);
    }

    /** 带模型引用的候选入口：引用盖进会话与请求，候选各节点据此选用户/平台模型。 */
    public CandidateOutcome runCandidate(long taskId, BookCreationSnapshot snapshot, CandidateJournal journal,
                                         com.linpj.novel.create.module.creation.pipeline.model.ModelRef modelRef) {
        var request = snapshot.request();
        request.setModelRef(modelRef);
        var outline = snapshot.outline();
        var usage = new StageUsage();
        usage.addTokens(journal.recordedTokens());
        var emitter = Objects.requireNonNullElse(journal.progressEmitter(), ProgressEmitter.discarding());
        var candidate = new CandidateSession(snapshot, journal, modelRef);
        long started = System.currentTimeMillis();
        try {
            if (streamSafetyGate == null || finalDraftGate == null || ruleChecker == null) {
                throw new CandidateRejected("候选安全门或规则校验未配置");
            }
            var budget = new ChapterBudget(budgetProperties.getChapter(), usage, started);
            // L6 提档：REFINED/PRECISE 先经 Planner 补场景（章卡目标/转折/锁定约束以冻结快照为准，不改写），
            // 正文回路后经 Polisher 润色并复核（复核不过回退原稿，与主流水线同语义，均走候选 journal 落账）。
            var mode = snapshot.effectiveMode();
            if (mode == CreationMode.REFINED || mode == CreationMode.PRECISE) {
                outline = planningStage.planCandidateOutline(snapshot, outline, candidate, usage, budget, taskId);
            }
            var draft = candidateRoundRunner.runCandidateRounds(request, taskId, emitter, usage, outline, budget, candidate, mode);
            var polished = candidatePolisher.polishCandidate(mode, draft, outline, candidate, usage, budget);
            var review = polished.review() != null ? polished.review() : draft.review();
            var gated = candidateGate.gateCandidate(polished.text(), outline, candidate, emitter, usage, budget, taskId);
            if (gated.repaired()) {
                review = candidateReviewer.reviewCandidate(gated.text(), outline, POST_GATE_ROUND, candidate, usage, budget).report();
            }
            if (candidate.blocked) {
                throw new CandidateRejected("候选终稿仍有阻断规则命中");
            }
            usage.setElapsedMs(System.currentTimeMillis() - started);
            int round = gated.repaired() ? POST_GATE_ROUND : polished.polished() ? 1 : draft.adoptedRound();
            String selectedStage = polished.polished() && !gated.repaired()
                    ? StageCode.POLISHING.name() : StageCode.WRITING.name();
            var result = new PipelineFinalResult(gated.text(), selectedStage, round, review,
                    gated.safetyDisposition());
            boolean degraded = snapshot.similarityDegraded() || !review.isApproved() || (budget != null && budget.degraded());
            return new CandidateOutcome(result, usage, degraded);
        } finally {
            emitter.complete();
        }
    }

    /** 候选结果记录类 */
    public record CandidateOutcome(PipelineFinalResult result, StageUsage usage, boolean degraded) {}

    /** 候选检查点记录类 */
    public record CandidateCheckpoint(String artifact, String checkedHash) {}

    /** 候选Journal接口 */
    public interface CandidateJournal {
        /** 续租 */
        void renew();
        /** 写入 */
        void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash);
        /** 恢复 */
        CandidateCheckpoint recover(StageCode stage, int round, String inputHash);
        /** 已记录令牌 */
        long recordedTokens();

        /** 模型 */
        default <T> T model(String node, Supplier<T> call) {
            return call.get();
        }

        /** 进度发射器（默认丢弃；整书创作流式桥接时由工作节点覆写） */
        default ProgressEmitter progressEmitter() {
            return ProgressEmitter.discarding();
        }
    }

    /** 候选已拒绝类 */
    public static class CandidateRejected extends RuntimeException {
        public CandidateRejected(String message) {
            super(message);
        }

        public CandidateRejected(String message, RuntimeException cause) {
            super(message, cause);
        }
    }

}
