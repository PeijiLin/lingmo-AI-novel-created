package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.bookcreation.BookLeaseLost;
import com.linpj.novel.create.bookcreation.BookModelFailure;
import java.util.function.Supplier;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.agent.CriticAgent;
import com.linpj.novel.create.agent.PlannerAgent;
import com.linpj.novel.create.agent.PolisherAgent;
import com.linpj.novel.create.agent.WriterAgent;
import com.linpj.novel.create.bookcreation.BookCreationSnapshot;
import com.linpj.novel.create.config.AutonomyProperties;
import com.linpj.novel.create.config.TraceContext;
import io.micrometer.core.instrument.MeterRegistry;
import com.linpj.novel.create.config.PipelineBudgetProperties;
import com.linpj.novel.create.config.PipelineFeatures;
import com.linpj.novel.create.mapper.novel.CreationStageArtifactMapper;
import com.linpj.novel.create.pojo.entity.CreationStageArtifact;
import com.linpj.novel.create.pojo.pipeline.AsyncCreationTaskMessage;
import com.linpj.novel.create.pojo.pipeline.ChapterOutline;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import com.linpj.novel.create.pojo.pipeline.CriticContext;
import com.linpj.novel.create.pojo.pipeline.Issue;
import com.linpj.novel.create.pojo.pipeline.PipelineRequest;
import com.linpj.novel.create.pojo.pipeline.PipelineFinalResult;
import com.linpj.novel.create.pojo.pipeline.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.pojo.pipeline.PlannerContext;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.pojo.pipeline.StageEvent;
import com.linpj.novel.create.pojo.pipeline.StageUsage;
import com.linpj.novel.create.pojo.pipeline.WriterContext;
import com.linpj.novel.create.producer.CreationEventProducer;
import com.linpj.novel.create.rule.NarrativeZone;
import com.linpj.novel.create.rule.RuleCheckContext;
import com.linpj.novel.create.rule.RuleCheckResult;
import com.linpj.novel.create.rule.RuleChecker;
import com.linpj.novel.create.rule.RuleExemptionService;
import com.linpj.novel.create.rule.RuleSeverity;
import com.linpj.novel.create.rule.RuleStage;
import com.linpj.novel.create.rule.RuleViolation;
import com.linpj.novel.create.security.FinalDraftGate;
import com.linpj.novel.create.security.SensitiveTerms;
import com.linpj.novel.create.security.StreamGuard;
import com.linpj.novel.create.security.StreamSafetyGate;
import com.linpj.novel.create.security.StreamSensitiveHitException;
import com.linpj.novel.create.service.ChapterOutlineStoreService;
import com.linpj.novel.create.service.CreationTaskService;
import com.linpj.novel.create.service.PlotThreadService;
import com.linpj.novel.create.utils.ChapterText;
import com.linpj.novel.create.utils.DraftTextSanitizer;
import com.linpj.novel.create.utils.JsonUtil;
import com.linpj.novel.create.worldstate.ContextAssemblyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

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
    private static final String NODE_WRITING_R1 = "WRITING:1";
    private static final String NODE_CRITIC_R1 = "CRITIC:1";
    private static final String NODE_POLISHING = "POLISHING:1";

    /** PRECISE 双稿总超时（两稿并行，对齐单稿 Writer 180s） */
    private static final Duration DUAL_DRAFT_TIMEOUT = Duration.ofSeconds(180);

    private final WriterAgent writerAgent;
    private final CriticAgent criticAgent;
    private final PlannerAgent plannerAgent;
    private final PolisherAgent polisherAgent;
    private final CreationTaskService creationTaskService;
    private final CreationStageArtifactMapper artifactMapper;
    /** 阶段产物落库协作者（Task 8 第四簇自本类拆出：实时落库 + 标记剥离 + 文本读回） */
    private final StageArtifactStore artifactStore;
    private final ContextAssemblyService contextAssemblyService;
    private final PlotThreadService plotThreadService;
    /** 终稿结算协作者（Task 8 第三簇自本类拆出：伏笔双路入账 + 正典提案提交门） */
    private final LedgerSettler ledgerSettler;
    private final ChapterOutlineStoreService outlineStoreService;
    private final CreationEventProducer creationEventProducer;
    private final PipelineFeatures pipelineFeatures;
    private final RuleChecker ruleChecker;
    private final RuleExemptionService ruleExemptionService;
    private final FinalDraftGate finalDraftGate;
    private final StreamSafetyGate streamSafetyGate;
    /** 写作重试执行器（Task 8 第六簇自本类拆出：普通重试 + 流式拦截重生成，主/候选链路共用） */
    private final WriterRetryExecutor writerRetryExecutor;
    /** 预算守卫配置（M5-F1：不可关闭，仅数值可配——降级语义为代码常量） */
    private final PipelineBudgetProperties budgetProperties;
    /** 预算守卫协作者（Task 8 第一簇自本类拆出：书级硬上限 + 章级会话 + L4 止损 + RAG 限额） */
    private final BudgetGuard budgetGuard;
    /** 节点 checkpoint（M5-F2 断点续跑：可空——旁路能力，离线装配/单测无数据库环境时缺位） */
    private final com.linpj.novel.create.worldstate.NodeCheckpointService checkpointService;
    /** 候选检查点恢复协作者（Task 8 第二簇自本类拆出：恢复/落账/指纹/预算拒绝） */
    private final CandidateCheckpointStore checkpointStore;
    /** 候选评审协作者（Task 8 第七簇自本类拆出：检查点恢复 + 模型评审 + 规则校验并入） */
    private final CandidateReviewer candidateReviewer;
    /** 候选安全关口协作者（Task 8 第八簇自本类拆出：POST 扫描/修复/人审拒绝 + 空稿拒绝） */
    private final CandidateGate candidateGate;
    /** 主链路定稿关口协作者（Task 8 第九簇自本类拆出：POST 修复式改写 + 人审队列 + dryRun） */
    private final FinalizeGate finalizeGate;
    /** 候选轮次编排协作者（Task 8 第十簇自本类拆出：重写回路 + PRECISE 双稿择优 + 预算分级） */
    private final CandidateRoundRunner candidateRoundRunner;
    /** 候选润色协作者（Task 8 第十一簇自本类拆出：润色→复核→回退语义） */
    private final CandidatePolisher candidatePolisher;
    /** 规划阶段协作者（Task 8 第十二簇自本类拆出：候选/主链路规划 + L2 分发；细纲预审经回调） */
    private final PlanningStage planningStage;
    /** 确定性规则校验协作者（Task 8 第十三簇自本类拆出：N3/N5 校验执行与并入） */
    private final RuleCheckStage ruleCheckStage;
    /** 主链路写作-评审回路协作者（Task 8 第十四簇自本类拆出：首写/首审分发 + 重写回路） */
    private final WriterCriticLoop writerCriticLoop;
    /** 主链路润色阶段协作者（Task 8 第十五簇自本类拆出：草稿态润色 + 复核 + 回退） */
    private final PolishStage polishStage;
    /** 模式编排协作者（Task 8 第十六簇自本类拆出：FAST/STANDARD/REFINED/PRECISE 拓扑编排） */
    private final ModeOrchestrator modeOrchestrator;
    /** 成本账本（M5-F4：可空——观测能力，任务终态单点入账） */
    private final com.linpj.novel.create.worldstate.CostLedgerService costLedgerService;
    /** 管道入口协作者（Task 8 第十八簇自本类拆出：三入口 + 可观测外膜 + 入参规范化） */
    private final PipelineEntry pipelineEntry;

    /** 指标注册表注入转发入口（可空安全：手工装配/单测无注册表时无操作） */
    @Autowired(required = false)
    public void setMeterRegistry(MeterRegistry meterRegistry) {
        if (pipelineEntry != null) {
            pipelineEntry.setMeterRegistry(meterRegistry);
        }
    }
    /** 自主性矩阵（自主性改造 R0：可空——离线装配/单测无自主性配置时缺位；
     *  null 或 enabled=false 均为逐字节现状行为） */
    private final AutonomyProperties autonomyProperties;
    /** Critic L2 网关（自主性改造 R1a：可空——试点包装，离线装配缺位时走 L1 现状） */
    private final com.linpj.novel.create.agent.CriticL2Gateway criticL2Gateway;
    /** Writer L2 网关（自主性改造 R2a：可空——首写位试点，缺位时走 L1 现状） */
    private final com.linpj.novel.create.agent.WriterL2Gateway writerL2Gateway;
    /** Planner L2 网关（自主性改造 R2b：可空——大纲位试点，缺位时走 L1 现状） */
    private final com.linpj.novel.create.agent.PlannerL2Gateway plannerL2Gateway;
    /** 提案提交门（自主性改造 R3：可空——Writer L2 提案闭环，缺位时提案保持 PENDING 待后续终稿重试） */
    private final com.linpj.novel.create.worldstate.ProposalCommitGate proposalCommitGate;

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
                                    RuleChecker ruleChecker) {
        this(writerAgent, criticAgent, plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, null);
    }

    /** 完整构造（含误报豁免服务——D6 误报闭环装配） */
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
                                    RuleExemptionService ruleExemptionService) {
        this(writerAgent, criticAgent, plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService, null, null, new PipelineBudgetProperties());
    }

    /** 含定稿前 gate、不含中置流式拦截的装配（单测/离线装配用：E2 前行为） */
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
                                    FinalDraftGate finalDraftGate) {
        this(writerAgent, criticAgent, plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService, finalDraftGate, null,
                new PipelineBudgetProperties());
    }

    /**
     * 兼容构造（测试/离线装配）：预算守卫不可关闭，默认数值实例兑底；
     * checkpoint 为旁路能力可空（无数据库环境零依赖）。
     */
    CreationPipelineService(WriterAgent writerAgent,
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
                                     PipelineBudgetProperties budgetProperties) {
        this(writerAgent, criticAgent, plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService, finalDraftGate, streamSafetyGate,
                budgetProperties, null);
    }

    /**
     * 兼容构造（测试/离线装配，含 checkpoint 无账本）：预算兑底、checkpoint/账本旁路可空。
     */
    CreationPipelineService(WriterAgent writerAgent,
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
                                     com.linpj.novel.create.worldstate.NodeCheckpointService checkpointService) {
        this(writerAgent, criticAgent, plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService, finalDraftGate, streamSafetyGate,
                budgetProperties, checkpointService, null, null, null, null, null, null);
    }

    /**
     * 生产装配（Spring 唯一注入点）：安全 gate + 流式拦截 + 预算守卫 + checkpoint + 成本账本 + 自主性矩阵 + Critic/Writer/Planner L2 网关。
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
                                     com.linpj.novel.create.worldstate.NodeCheckpointService checkpointService,
                                     com.linpj.novel.create.worldstate.CostLedgerService costLedgerService,
                                     AutonomyProperties autonomyProperties,
                                     com.linpj.novel.create.agent.CriticL2Gateway criticL2Gateway,
                                     com.linpj.novel.create.agent.WriterL2Gateway writerL2Gateway,
                                     com.linpj.novel.create.agent.PlannerL2Gateway plannerL2Gateway,
                                     com.linpj.novel.create.worldstate.ProposalCommitGate proposalCommitGate) {
        this.writerAgent = writerAgent;
        this.criticAgent = criticAgent;
        this.plannerAgent = plannerAgent;
        this.polisherAgent = polisherAgent;
        this.creationTaskService = creationTaskService;
        this.artifactMapper = artifactMapper;
        this.artifactStore = new StageArtifactStore(artifactMapper);
        this.contextAssemblyService = contextAssemblyService;
        this.plotThreadService = plotThreadService;
        this.outlineStoreService = outlineStoreService;
        this.creationEventProducer = creationEventProducer;
        this.pipelineFeatures = pipelineFeatures;
        this.ruleChecker = ruleChecker;
        this.ruleExemptionService = ruleExemptionService;
        this.finalDraftGate = finalDraftGate;
        this.streamSafetyGate = streamSafetyGate;
        this.writerRetryExecutor = new WriterRetryExecutor(writerAgent, streamSafetyGate);
        this.budgetProperties = budgetProperties;
        this.budgetGuard = new BudgetGuard(creationTaskService, budgetProperties);
        this.checkpointService = checkpointService;
        this.checkpointStore = new CandidateCheckpointStore(checkpointService);
        this.candidateReviewer = new CandidateReviewer(criticAgent, ruleChecker, checkpointStore, RULE_CHECK_ROUND);
        this.candidateGate = new CandidateGate(finalDraftGate, checkpointStore, writerRetryExecutor, POST_GATE_ROUND);
        this.finalizeGate = new FinalizeGate(finalDraftGate, writerAgent, contextAssemblyService, artifactStore, POST_GATE_ROUND);
        this.candidateRoundRunner = new CandidateRoundRunner(candidateGate, candidateReviewer, checkpointStore, writerAgent, PRECISE_REJECTED_ROUND, PRECISE_WINNER_ROUND);
        this.candidatePolisher = new CandidatePolisher(polisherAgent, criticAgent, POLISH_VERIFY_ROUND);
        this.ruleCheckStage = new RuleCheckStage(ruleChecker, ruleExemptionService, artifactStore, RULE_CHECK_ROUND);
        this.planningStage = new PlanningStage(plannerAgent, plannerL2Gateway, autonomyProperties, creationTaskService,
                checkpointService, outlineStoreService, contextAssemblyService, artifactStore, checkpointStore,
                NODE_PLANNING, ruleCheckStage::runOutlineRuleCheck);
        this.writerCriticLoop = new WriterCriticLoop(writerAgent, criticAgent, writerL2Gateway, criticL2Gateway,
                autonomyProperties, creationTaskService, contextAssemblyService, checkpointService, artifactStore,
                checkpointStore, writerRetryExecutor, ruleCheckStage,
                NODE_WRITING_R1, NODE_CRITIC_R1, REVISION_BUDGET_RATIO, ADOPTED_ROUND, DEFAULT_RAG_TOP_K);
        this.polishStage = new PolishStage(polisherAgent, criticAgent, contextAssemblyService, creationTaskService,
                streamSafetyGate, artifactStore, checkpointStore, finalizeGate, POLISH_VERIFY_ROUND, NODE_POLISHING);
        this.costLedgerService = costLedgerService;
        this.autonomyProperties = autonomyProperties;
        this.criticL2Gateway = criticL2Gateway;
        this.writerL2Gateway = writerL2Gateway;
        this.plannerL2Gateway = plannerL2Gateway;
        this.proposalCommitGate = proposalCommitGate;
        this.ledgerSettler = new LedgerSettler(plotThreadService, proposalCommitGate);
        this.modeOrchestrator = new ModeOrchestrator(writerAgent, writerCriticLoop, planningStage, polishStage,
                finalizeGate, ledgerSettler, artifactStore, writerRetryExecutor, ruleCheckStage, streamSafetyGate,
                creationTaskService, contextAssemblyService, PIPELINE_SCHEDULER, DUAL_DRAFT_TIMEOUT,
                NODE_WRITING_R1, PRECISE_REJECTED_ROUND, PRECISE_WINNER_ROUND, DEFAULT_RAG_TOP_K,
                budgetGuard, pipelineFeatures, costLedgerService);
        this.pipelineEntry = new PipelineEntry(creationTaskService, creationEventProducer, modeOrchestrator,
                pipelineFeatures, autonomyProperties, PIPELINE_SCHEDULER, new PipelineMetrics(null));
    }

    // ------------------------------------------------------------------
    // 入口：同步 SSE 模式（阶段1-3 主路径）
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 预算守卫（M5-F1）：已拆出至 BudgetGuard（Task 8 第一簇），本类仅保留调用点
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 节点 checkpoint（M5-F2：旁路落账 + 输入指纹；PLANNING 已恢复，Writer/Critic 恢复下一批）
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // FAST：Writer 单链路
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
        var request = snapshot.request();
        var outline = snapshot.outline();
        var usage = new StageUsage();
        usage.addTokens(journal.recordedTokens());
        var emitter = ProgressEmitter.discarding();
        var candidate = new CandidateSession(snapshot, journal);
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

    public record CandidateOutcome(PipelineFinalResult result, StageUsage usage, boolean degraded) {}

    public record CandidateCheckpoint(String artifact, String checkedHash) {}

    public interface CandidateJournal {
        void renew();
        void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash);
        CandidateCheckpoint recover(StageCode stage, int round, String inputHash);
        long recordedTokens();

        default <T> T model(String node, Supplier<T> call) {
            return call.get();
        }
    }

    public static class CandidateRejected extends RuntimeException {
        public CandidateRejected(String message) {
            super(message);
        }

        CandidateRejected(String message, RuntimeException cause) {
            super(message, cause);
        }
    }

}
