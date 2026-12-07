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

    /** 中置流式拦截的最大重生成次数（M4-E2：一次为限，避免"拦截-重生成"死循环烧钱） */
    private static final int MAX_STREAM_REGENERATIONS = 1;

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
    private final ContextAssemblyService contextAssemblyService;
    private final PlotThreadService plotThreadService;
    private final ChapterOutlineStoreService outlineStoreService;
    private final CreationEventProducer creationEventProducer;
    private final PipelineFeatures pipelineFeatures;
    private final RuleChecker ruleChecker;
    private final RuleExemptionService ruleExemptionService;
    private final FinalDraftGate finalDraftGate;
    private final StreamSafetyGate streamSafetyGate;
    /** 预算守卫配置（M5-F1：不可关闭，仅数值可配——降级语义为代码常量） */
    private final PipelineBudgetProperties budgetProperties;
    /** 节点 checkpoint（M5-F2 断点续跑：可空——旁路能力，离线装配/单测无数据库环境时缺位） */
    private final com.linpj.novel.create.worldstate.NodeCheckpointService checkpointService;
    /** 成本账本（M5-F4：可空——观测能力，任务终态单点入账） */
    private final com.linpj.novel.create.worldstate.CostLedgerService costLedgerService;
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
        this.contextAssemblyService = contextAssemblyService;
        this.plotThreadService = plotThreadService;
        this.outlineStoreService = outlineStoreService;
        this.creationEventProducer = creationEventProducer;
        this.pipelineFeatures = pipelineFeatures;
        this.ruleChecker = ruleChecker;
        this.ruleExemptionService = ruleExemptionService;
        this.finalDraftGate = finalDraftGate;
        this.streamSafetyGate = streamSafetyGate;
        this.budgetProperties = budgetProperties;
        this.checkpointService = checkpointService;
        this.costLedgerService = costLedgerService;
        this.autonomyProperties = autonomyProperties;
        this.criticL2Gateway = criticL2Gateway;
        this.writerL2Gateway = writerL2Gateway;
        this.plannerL2Gateway = plannerL2Gateway;
        this.proposalCommitGate = proposalCommitGate;
    }

    // ------------------------------------------------------------------
    // 入口：同步 SSE 模式（阶段1-3 主路径）
    // ------------------------------------------------------------------

    /**
     * 同步模式入口：订阅返回 SSE 混合事件流（stage + content），管道在弹性线程上执行
     */
    public Flux<ServerSentEvent<String>> run(PipelineRequest request) {
        validate(request);
        Long taskId = creationTaskService.createRunningTask(
                request.getBookId(), request.getChapterId(), request.getMode().name(),
                featureSnapshot(request));
        ProgressEmitter emitter = ProgressEmitter.create();
        // P0-01：正文出口统一剥离伏笔注释/markdown 标记，跨 chunk 的半截标记由过滤器暂存
        emitter.setContentFilter(new com.linpj.novel.create.utils.DraftStreamSanitizer());
        return emitter.asFlux()
                .doOnSubscribe(subscription -> PIPELINE_SCHEDULER.schedule(() -> {
                    try {
                        executePipeline(request, taskId, emitter);
                    } catch (Exception e) {
                        // executePipeline 内部已兜底，这里防御状态机外的意外异常
                        log.error("管道执行意外异常: mode={}, bookId={}", request.getMode(), request.getBookId(), e);
                        emitter.error(e);
                    }
                }));
    }

    // ------------------------------------------------------------------
    // 入口：异步 Kafka 模式（阶段4，整章/批量生成）
    // ------------------------------------------------------------------

    /**
     * 提交异步创作任务：创建 PENDING 任务 + 投递 Kafka，立即返回任务 ID。
     * 消费者拿到锁 + 幂等栅栏（PENDING -> RUNNING CAS）后才跑管道；
     * 进度不走 SSE，前端轮询 GET /pipeline/task/{id}。
     */
    public Long submitAsyncTask(PipelineRequest request) {
        validate(request);
        Long taskId = creationTaskService.createPendingTask(
                request.getBookId(), request.getChapterId(), request.getMode().name(),
                AsyncCreationTaskMessage.of(null, request));
        creationEventProducer.sendCreationTask(AsyncCreationTaskMessage.of(taskId, request));
        return taskId;
    }

    /**
     * 异步执行管道（消费者专用）：丢弃事件流，进度靠 creation_task 状态机。
     * 幂等栅栏（PENDING -> RUNNING CAS）由消费者先行推进，此处直接执行状态机。
     */
    public void runAsync(Long taskId, PipelineRequest request) {
        validate(request);
        executePipeline(request, taskId, ProgressEmitter.discarding());
    }

    // ------------------------------------------------------------------
    // 状态机
    // ------------------------------------------------------------------

    private void executePipeline(PipelineRequest request, Long taskId, ProgressEmitter emitter) {
        long startAt = System.currentTimeMillis();
        StageUsage usage = new StageUsage();
        // 运行时开关一次性解析（与落库快照同源）：后续各节点按此执行（v2.0 设计 7.1）
        Map<String, Boolean> features = pipelineFeatures.merged(request.getFeatures());
        // 预算守卫（M5-F1 三级链之首）：书级硬上限校验（超限拒绝启动）+ 章级会话打开。
        // 守卫不可关闭（TC-30 契约）：预算数值可配，降级语义是代码常量；
        // 书级超限由状态机 catch 转 failTask（未完成报告随 error 转人工），与 L4 止损同一路径
        try {
            ChapterBudget budget = openChapterBudget(request, usage, startAt);
            PipelineOutcome outcome = switch (request.getMode()) {
                case FAST -> runFast(request, taskId, emitter, usage);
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
                        request.getBookId(), request.getChapterId());
            } catch (Exception e) {
                log.debug("成本入账异常（忽略，服务层已静默兜底）: taskId={}, {}", taskId, e.getMessage());
            }
        }
        emitter.complete();
    }

    // ------------------------------------------------------------------
    // 预算守卫（M5-F1：书级硬上限 -> 章级两维会话；轮级 40% 在重写回路）
    // ------------------------------------------------------------------

    /**
     * 书级预算校验 + 打开章级会话：
     * - 硬上限：该书累计 token（含 FAILED 任务）超上限 → 拒绝启动（executePipeline 兜底转 failTask，
     *   已完成的章节不受影响）；与安全层同属不可让渡域——烧穿预算前先停笔。
     * - 80% 水位：告警留痕（预算事件日志；结构化落账随 B3 checkpoint 节点留痕一起收口）。
     * - 查询容错：聚合失败按 0 处理——预算是守卫不是闸门，查询故障不拦死创作（失败率与误拦的取舍）。
     */
    private ChapterBudget openChapterBudget(PipelineRequest request, StageUsage usage, long startAt) {
        long bookTokens = 0;
        if (request.getBookId() != null) {
            try {
                bookTokens = creationTaskService.sumBookTokens(request.getBookId());
            } catch (Exception e) {
                log.warn("书级预算查询失败（按 0 处理）: bookId={}", request.getBookId());
            }
        }
        long bookMax = budgetProperties.getBook().getMaxTokens();
        if (bookMax > 0 && bookTokens > bookMax) {
            throw new BudgetExhaustedException(String.format(
                    "书级预算硬上限已耗尽: bookId=%s, 已用 %d / 上限 %d tokens——"
                            + "新章生成被拒绝（已完成章节不受影响）；续写请上调预算或重算统计",
                    request.getBookId(), bookTokens, bookMax));
        }
        if (bookMax > 0 && bookTokens > bookMax * BudgetLevel.ALERT_RATIO) {
            log.warn("书级预算接近上限（水位告警）: bookId={}, 已用 {} / {} tokens",
                    request.getBookId(), bookTokens, bookMax);
        }
        return new ChapterBudget(budgetProperties.getChapter(), usage, startAt);
    }

    /**
     * 生成节点前置检查：L4 止损——预算超限 20% 缓冲后停笔。
     * 已完成产物保留（artifact 实时落库），failTask.error 携带预算报告转人工。
     */
    private static void guardForGeneration(ChapterBudget budget, Long taskId, String node) {
        if (budget != null && budget.level().atLeast(BudgetLevel.L4)) {
            throw new BudgetExhaustedException(String.format(
                    "章级预算止损（L4）: taskId=%s, 节点=%s——停止后续生成，已完成产物已落库，转人工决策",
                    taskId, node));
        }
    }

    /**
     * L1+ 预警下 RAG 召回数减半（保底 1）。注入 WriterContext 字段而非装配器——
     * 预算是运行时状态，装配器保持账本职责单一。
     */
    private static void applyBudgetRagLimit(WriterContext context, ChapterBudget budget) {
        if (context == null || budget == null) {
            return;
        }
        int limit = budget.ragTopLimit(DEFAULT_RAG_TOP_K);
        if (limit < DEFAULT_RAG_TOP_K) {
            context.setRagTopLimit(limit);
        }
    }

    // ------------------------------------------------------------------
    // 节点 checkpoint（M5-F2：旁路落账 + 输入指纹；PLANNING 已恢复，Writer/Critic 恢复下一批）
    // ------------------------------------------------------------------

    /** Planner 节点输入指纹（复用判据：作者指令/章节未变才可恢复产物） */
    private static String planningInputHash(PipelineRequest request) {
        return sha256Of("book=" + request.getBookId()
                + "|chapter=" + request.getChapterId()
                + "|input=" + request.getUserInput()
                + "|type=" + request.getCreationType());
    }

    /** 内容指纹（节点输入哈希的通用口径：null 容忍拼接） */
    private static String sha256Of(String content) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of()
                    .formatHex(digest.digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // SHA-256 不可用时退化 hash：仍可区分输入变更（弱化但非失效）
            return Integer.toHexString(content.hashCode());
        }
    }

    /** 节点成功旁路落账（薄封装：服务缺位/故障静默——续跑资格损失绝不阻断管道） */
    private void markNodeSucceeded(Long taskId, String nodeId, String inputHash, long tokens, String note) {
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

    // ------------------------------------------------------------------
    // FAST：Writer 单链路
    // ------------------------------------------------------------------

    private PipelineOutcome runFast(PipelineRequest request, Long taskId, ProgressEmitter emitter, StageUsage usage) {
        final int total = 1;
        emitter.emitStage(StageEvent.started(StageCode.WRITING, 1, total));
        creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
        WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, null);
        WriterAgent.WriteResult result = writeFirstDraft(request, taskId, emitter, writerContext);
        // 定稿前安全 gate（M4-E3）：命中则修复式改写，改写稿整体重置客户端缓冲后重发
        GatedDraft gated = gateBeforeFinalize(request, taskId, null, result.text());
        if (gated.repaired()) {
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
            emitter.emitContent(gated.text());
        }
        saveArtifact(taskId, StageCode.WRITING, 1, Map.of("text", gated.text()), result.tokens());
        usage.addTokens(result.tokens());
        usage.setStages(usage.getStages() + 1);
        settlePlotLedger(request, gated.text());
        settleProposals(request, taskId);
        return gated.selected(StageCode.WRITING, 1, null, false);
    }

    // ------------------------------------------------------------------
    // STANDARD：Writer -> Critic 闭环（含重写回路）
    // ------------------------------------------------------------------

    private PipelineOutcome runStandard(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                 StageUsage usage, Map<String, Boolean> features, ChapterBudget budget) {
        DraftOutcome outcome = runWriterCriticLoop(request, taskId, emitter, usage, null, 1, 2, features, budget);
        // 定稿前安全 gate（M4-E3）
        GatedDraft gated = gateBeforeFinalize(request, taskId, null, outcome.draft());
        if (gated.repaired()) {
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, Math.max(1, outcome.adoptedRound())));
            emitter.emitContent(gated.text());
        }
        settlePlotLedger(request, gated.text());
        settleProposals(request, taskId);
        return gated.selected(StageCode.WRITING, outcome.adoptedRound(), outcome.review(),
                outcome.degraded() || (budget != null && budget.degraded()));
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
                outline = planCandidateOutline(snapshot, outline, candidate, usage, budget, taskId);
            }
            var draft = runCandidateRounds(request, taskId, emitter, usage, outline, budget, candidate, mode);
            var polished = polishCandidate(mode, draft, outline, candidate, usage, budget);
            var review = polished.review() != null ? polished.review() : draft.review();
            var gated = gateCandidate(polished.text(), outline, candidate, emitter, usage, budget, taskId);
            if (gated.repaired()) {
                review = reviewCandidate(gated.text(), outline, POST_GATE_ROUND, candidate, usage, budget).report();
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

    /** L6 候选 Planner：只采纳场景安排，标题/梗概（章卡目标与转折）不采纳 Planner 产物；失败降级为卡大纲直写。 */
    private ChapterOutline planCandidateOutline(BookCreationSnapshot snapshot, ChapterOutline cardOutline,
                                                CandidateSession candidate, StageUsage usage, ChapterBudget budget, long taskId) {
        String inputHash = planningInputHash(snapshot.request());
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
            guardForGeneration(budget, taskId, "候选规划");
            PlannerAgent.PlanResult result;
            try {
                result = candidate.journal.model("PLANNING:1:" + inputHash,
                        () -> plannerAgent.plan(snapshot.plannerContext()));
            } catch (BookModelFailure | BookLeaseLost
                     | org.springframework.dao.DataAccessException
                     | com.linpj.novel.create.bookcreation.BookAgentStrictOutcomes.WaitingAuthorException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("候选 Planner 失败，降级为章节卡大纲直写: {}", e.getMessage());
                return cardOutline;
            }
            if (result == null || result.outline() == null) {
                return cardOutline;
            }
            planned = result.outline();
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

    private record PolishedDraft(String text, ReviewReport review, boolean polished) {}

    /** L6 Polisher（候选版）：润色→Critic 复核，未通过或失败回退原稿；预算触顶（L3）直接跳过。 */
    private PolishedDraft polishCandidate(CreationMode mode, DraftOutcome draft, ChapterOutline outline,
                                          CandidateSession candidate, StageUsage usage, ChapterBudget budget) {
        var fallback = new PolishedDraft(draft.draft(), null, false);
        if (mode != CreationMode.REFINED && mode != CreationMode.PRECISE) {
            return fallback;
        }
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            budget.markDegraded();
            return fallback;
        }
        String inputHash = textHash(draft.draft());
        String polishedText = null;
        var saved = candidate.journal.recover(StageCode.POLISHING, 1, inputHash);
        if (saved != null) {
            try {
                var artifact = JsonUtil.fromJson(saved.artifact(), Map.class);
                Object text = artifact == null ? null : artifact.get("text");
                if (text instanceof String value && textHash(value).equals(saved.checkedHash())
                        && !ChapterText.isEmpty(value)) {
                    polishedText = value;
                }
            } catch (RuntimeException ignored) {
                polishedText = null;
            }
        }
        if (polishedText == null) {
            PolisherAgent.PolishResult result;
            try {
                result = candidate.journal.model("POLISHING:1:" + inputHash,
                        () -> polisherAgent.polish(draft.draft(), candidate.snapshot.style(), chunk -> { }));
            } catch (BookModelFailure | BookLeaseLost
                     | org.springframework.dao.DataAccessException
                     | com.linpj.novel.create.bookcreation.BookAgentStrictOutcomes.WaitingAuthorException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("候选 Polisher 失败，降级采用原稿: {}", e.getMessage());
                return fallback;
            }
            if (result == null || ChapterText.isEmpty(result.text())) {
                return fallback;
            }
            polishedText = DraftTextSanitizer.clean(result.text());
            candidate.journal.write(StageCode.POLISHING, 1, Map.of("text", polishedText),
                    result.tokens(), polishedText, inputHash);
            usage.addTokens(result.tokens());
            usage.setStages(usage.getStages() + 1);
        }
        CriticAgent.ReviewResult verify;
        final String polishedFinal = polishedText;
        try {
            verify = candidate.journal.model("CRITIC:POLISH_VERIFY:" + inputHash,
                    () -> criticAgent.verifyPolish(candidate.snapshot.critic(polishedFinal, outline), draft.draft()));
        } catch (BookModelFailure | BookLeaseLost
                 | org.springframework.dao.DataAccessException
                 | com.linpj.novel.create.bookcreation.BookAgentStrictOutcomes.WaitingAuthorException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("候选润色复核失败，回退原稿: {}", e.getMessage());
            return fallback;
        }
        if (verify == null || verify.report() == null) {
            return fallback;
        }
        candidate.journal.write(StageCode.CRITIC, POLISH_VERIFY_ROUND, verify.report(),
                verify.tokens(), polishedText, "verify:" + inputHash);
        usage.addTokens(verify.tokens());
        usage.setStages(usage.getStages() + 1);
        if (!verify.report().isApproved()) {
            return fallback;
        }
        return new PolishedDraft(polishedText, verify.report(), true);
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

    private static final class CandidateSession {
        final BookCreationSnapshot snapshot;
        final CandidateJournal journal;
        boolean blocked;

        CandidateSession(BookCreationSnapshot snapshot, CandidateJournal journal) {
            this.snapshot = snapshot;
            this.journal = journal;
        }
    }

    private static void requireCandidateReviewBudget(ChapterBudget budget) {
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            throw new CandidateRejected("预算不足，无法完成候选审查");
        }
    }

    private WriterAgent.WriteResult writeCandidate(WriterContext context, ProgressEmitter emitter,
                                                   ReviewReport review, String draft, CandidateSession candidate,
                                                   int round, String inputHash) {
        var written = writeWithRetry(context, emitter, review, draft, candidate.journal, "WRITING:" + round + ":" + inputHash);
        String text = DraftTextSanitizer.clean(written.text());
        if (ChapterText.isEmpty(text)) {
            candidate.journal.write(StageCode.WRITING, EMPTY_CANDIDATE_ROUND, Map.of("reason", "EMPTY_DRAFT"),
                    written.tokens(), null, null);
            throw new CandidateRejected("未生成有效候选正文");
        }
        return new WriterAgent.WriteResult(text, written.tokens());
    }

    private static final int EMPTY_CANDIDATE_ROUND = 94;

    private record WritingInput(String draft, ReviewReport review) {}
    private record SavedWriting(String text) {}

    private static String textHash(String draft) {
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(draft));
    }

    private static String writingInputHash(String draft, ReviewReport review) {
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(new WritingInput(draft, review)));
    }

    private String recoverWriting(CandidateSession candidate, int round, String inputHash) {
        var saved = candidate.journal.recover(StageCode.WRITING, round, inputHash);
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

    private void saveCandidateWriting(CandidateSession candidate, int round, WriterAgent.WriteResult result, String inputHash) {
        candidate.journal.write(StageCode.WRITING, round, Map.of("text", result.text()), result.tokens(),
                result.text(), inputHash);
    }

    private DraftOutcome runCandidateRounds(PipelineRequest request, long taskId, ProgressEmitter emitter,
                                             StageUsage usage, ChapterOutline outline, ChapterBudget budget,
                                             CandidateSession candidate, CreationMode mode) {
        var writerContext = candidate.snapshot.writer(outline);
        var rewrite = candidate.snapshot.rewriteSource();
        ReviewReport authorFeedback = rewrite == null ? null : authorFeedback(rewrite.feedback());
        String draft = null;
        ReviewReport review = null;
        int adoptedRound = 0;
        int startRound = 1;
        // L6 PRECISE：首轮双稿择优（顺序双变体 + 检查点去重；主流水线为并行，候选路径以确定性换简洁）。
        // 预算 L1+ 关双稿降级单稿、L3 跳过双评保序取 A，与主流水线同语义；双稿失败（非严格类）降级单稿。
        if (mode == CreationMode.PRECISE && rewrite == null) {
            if (budget != null && budget.level().atLeast(BudgetLevel.L1)) {
                log.warn("预算预警（L1+）：候选 PRECISE 关闭双稿，降级单稿链路: taskId={}", taskId);
                budget.markDegraded();
            } else {
                try {
                    var dual = runPreciseDualRound(candidate, writerContext, outline, usage, budget, taskId);
                    draft = dual.text();
                    review = dual.review();
                    adoptedRound = 1;
                    startRound = 2;
                } catch (BookModelFailure | BookLeaseLost
                         | org.springframework.dao.DataAccessException
                         | com.linpj.novel.create.bookcreation.BookAgentStrictOutcomes.WaitingAuthorException e) {
                    throw e;
                } catch (RuntimeException e) {
                    log.warn("候选 PRECISE 双稿失败，降级单稿: {}", e.getMessage());
                    draft = null;
                    review = null;
                    adoptedRound = 0;
                    startRound = 1;
                }
            }
        }
        for (int round = startRound; round <= request.getMaxRewriteRounds() + 1; round++) {
            int revision = round - 1;
            if (review != null && (review.isApproved() || !shouldRewrite(review, revision, false))) {
                break;
            }
            String inputDraft = round == 1 && rewrite != null ? rewrite.text() : draft;
            ReviewReport inputReview = round == 1 && rewrite != null ? authorFeedback : review;
            String inputHash = writingInputHash(inputDraft, inputReview);
            String restored = recoverWriting(candidate, round, inputHash);
            if (restored == null) {
                guardForGeneration(budget, taskId, "候选写作");
                if (revision > 0 && budget.level().atLeast(BudgetLevel.L2)
                        && (revision > 1 || !shouldRewrite(review, revision, true) || budget.level().atLeast(BudgetLevel.L3))) {
                    if (budget.level().atLeast(BudgetLevel.L3)) {
                        budget.markDegraded();
                    }
                    break;
                }
                var written = writeCandidate(writerContext, emitter, inputReview, inputDraft, candidate, round, inputHash);
                saveCandidateWriting(candidate, round, written, inputHash);
                usage.addTokens(written.tokens());
                draft = written.text();
            } else {
                draft = restored;
            }
            usage.setStages(usage.getStages() + 1);
            review = reviewCandidate(draft, outline, round, candidate, usage, budget).report();
            adoptedRound = round;
        }
        return new DraftOutcome(draft, !review.isApproved(), adoptedRound, false, review);
    }

    private record DualOutcome(String text, ReviewReport review) {}

    /** L6 PRECISE 首轮：双变体顺序生成（各自检查点去重）→ 双评择优（分数高者胜、平局取 A）→ 胜稿进重写回路。 */
    private DualOutcome runPreciseDualRound(CandidateSession candidate, WriterContext writerContext,
                                            ChapterOutline outline, StageUsage usage, ChapterBudget budget, long taskId) {
        String inputHash = writingInputHash(null, null);
        var resultA = writeVariantCandidate(candidate, writerContext, 1, inputHash, budget, taskId);
        var resultB = writeVariantCandidate(candidate, writerContext, 2, inputHash, budget, taskId);
        usage.addTokens(resultA.tokens() + resultB.tokens());
        boolean pickByScore = !(budget != null && budget.level().atLeast(BudgetLevel.L3));
        var reviewA = reviewCandidate(resultA.text(), outline, 1, candidate, usage, budget);
        boolean blockedA = candidate.blocked;
        CriticAgent.ReviewResult reviewB = null;
        boolean blockedB = false;
        boolean bWins = false;
        if (pickByScore) {
            reviewB = reviewCandidate(resultB.text(), outline, 1, candidate, usage, budget);
            blockedB = candidate.blocked;
            bWins = scoreOf(reviewB.report()) > scoreOf(reviewA.report());
        } else {
            budget.markDegraded();
        }
        var selected = bWins ? resultB : resultA;
        var loser = bWins ? resultA : resultB;
        int selectedVariant = bWins ? 2 : 1;
        candidate.blocked = bWins ? blockedB : blockedA;
        candidate.journal.write(StageCode.WRITING, 1, Map.of("text", selected.text(), "variant", selectedVariant),
                selected.tokens(), selected.text(), inputHash);
        if (pickByScore) {
            candidate.journal.write(StageCode.WRITING, PRECISE_REJECTED_ROUND,
                    Map.of("text", loser.text(), "variant", bWins ? 1 : 2, "note", "precise-loser"),
                    loser.tokens(), loser.text(), inputHash + ":loser");
        }
        candidate.journal.write(StageCode.CRITIC, PRECISE_WINNER_ROUND, Map.of(
                "winner", bWins ? "B" : "A", "variant", selectedVariant, "adoptedRound", 1,
                "budgetExhausted", reviewB == null), 0, null, null);
        usage.setStages(usage.getStages() + 1);
        return new DualOutcome(selected.text(), (bWins ? reviewB : reviewA).report());
    }

    private WriterAgent.WriteResult writeVariantCandidate(CandidateSession candidate, WriterContext writerContext,
                                                          int variant, String inputHash, ChapterBudget budget, long taskId) {
        String variantHash = inputHash + ":variant" + variant;
        var saved = candidate.journal.recover(StageCode.WRITING, 1, variantHash);
        if (saved != null) {
            try {
                var artifact = JsonUtil.fromJson(saved.artifact(), Map.class);
                Object text = artifact == null ? null : artifact.get("text");
                if (text instanceof String value && textHash(value).equals(saved.checkedHash())
                        && !ChapterText.isEmpty(value)) {
                    return new WriterAgent.WriteResult(value, 0);
                }
            } catch (RuntimeException ignored) {
                // 检查点不可读：重新生成（宁可重做不可用错稿）
            }
        }
        guardForGeneration(budget, taskId, "PRECISE 双稿变体");
        var result = candidate.journal.model("WRITING:1:variant" + variant + ":" + inputHash,
                () -> writerAgent.writeVariant(writerContext, variant, chunk -> { }));
        String text = DraftTextSanitizer.clean(result.text());
        if (ChapterText.isEmpty(text)) {
            throw new CandidateRejected("PRECISE 变体稿为空");
        }
        candidate.journal.write(StageCode.WRITING, 1, Map.of("text", text, "variant", variant),
                result.tokens(), text, variantHash);
        return new WriterAgent.WriteResult(text, result.tokens());
    }

    private static ReviewReport authorFeedback(String text) {
        var issue = new Issue();
        issue.setSeverity("HIGH");
        issue.setType("AUTHOR_FEEDBACK");
        issue.setProblem("作者要求修订原稿");
        issue.setSuggestion(text);
        var report = new ReviewReport();
        report.setIssues(List.of(issue));
        return report;
    }

    private CriticAgent.ReviewResult reviewCandidate(String draft, ChapterOutline outline, int round,
                                                     CandidateSession candidate, StageUsage usage, ChapterBudget budget) {
        candidate.journal.renew();
        String inputHash = textHash(draft);
        var saved = candidate.journal.recover(StageCode.CRITIC, round, inputHash);
        ReviewReport restored = restoreReview(saved, inputHash);
        CriticAgent.ReviewResult review;
        if (restored != null) {
            review = new CriticAgent.ReviewResult(restored, 0);
        } else {
            requireCandidateReviewBudget(budget);
            try {
                review = candidate.journal.model("CRITIC:" + round + ":" + inputHash,
                        () -> criticAgent.review(candidate.snapshot.critic(draft, outline)));
            } catch (BookModelFailure | BookLeaseLost | org.springframework.dao.DataAccessException | com.linpj.novel.create.bookcreation.BookAgentStrictOutcomes.WaitingAuthorException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new CandidateRejected("候选审查无法完成", e);
            }
            if (review == null || review.report() == null) {
                throw new CandidateRejected("候选审查结果为空");
            }
            candidate.journal.write(StageCode.CRITIC, round, review.report(), review.tokens(), draft, inputHash);
        }
        RuleCheckResult rules;
        try {
            rules = ruleChecker.check(candidate.snapshot.rules(draft, outline));
        } catch (RuntimeException e) {
            throw new CandidateRejected("候选规则校验无法完成", e);
        }
        candidate.journal.write(StageCode.CRITIC, RULE_CHECK_ROUND,
                Map.of("reviewRound", round, "blocking", rules.getBlocking(), "shadow", rules.getShadow(),
                        "executed", rules.getExecutedRules(), "failed", rules.getFailedRules()), 0, null, null);
        if (!rules.getFailedRules().isEmpty()) {
            throw new CandidateRejected("候选规则校验无法完成");
        }
        candidate.blocked = rules.hasBlocking();
        ReviewReport report = mergeRulesIntoReport(review.report(), rules.getBlocking());
        if (candidate.blocked) {
            report.setApproved(false);
        }
        usage.addTokens(review.tokens());
        usage.setStages(usage.getStages() + 1);
        return new CriticAgent.ReviewResult(report, review.tokens());
    }

    private ReviewReport restoreReview(CandidateCheckpoint saved, String inputHash) {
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

    private GatedDraft gateCandidate(String draft, ChapterOutline outline, CandidateSession candidate,
                                     ProgressEmitter emitter, StageUsage usage, ChapterBudget budget, long taskId) {
        candidate.journal.renew();
        var hits = scanCandidate(draft);
        long bookId = candidate.snapshot.bookId();
        if (hits.isEmpty()) {
            finalDraftGate.recordPass(bookId, null, draft.length());
            return new GatedDraft(draft, false, SafetyDisposition.PASSED);
        }
        ReviewReport repair = FinalDraftGate.repairReport(hits);
        String inputHash = writingInputHash(draft, repair);
        String restored = recoverWriting(candidate, POST_GATE_ROUND, inputHash);
        WriterAgent.WriteResult repaired;
        if (restored == null) {
            guardForGeneration(budget, taskId, "候选安全修复");
            finalDraftGate.recordRewrite(bookId, null, hits, draft.length());
            repaired = writeCandidate(candidate.snapshot.writer(outline), emitter, repair, draft, candidate,
                    POST_GATE_ROUND, inputHash);
        } else {
            repaired = new WriterAgent.WriteResult(restored, 0);
        }
        usage.addTokens(repaired.tokens());
        usage.setStages(usage.getStages() + 1);
        var remaining = scanCandidate(repaired.text());
        boolean passed = remaining.isEmpty();
        if (restored == null) {
            candidate.journal.write(StageCode.WRITING, POST_GATE_ROUND, Map.of("text", repaired.text(),
                    "action", passed ? FinalDraftGate.ACTION_REWRITE : FinalDraftGate.ACTION_MANUAL_REVIEW,
                    "hits", FinalDraftGate.describe(passed ? hits : remaining)), repaired.tokens(), repaired.text(), inputHash);
        }
        if (!passed) {
            finalDraftGate.recordManualReview(bookId, null, remaining, repaired.text().length());
            throw new CandidateRejected("候选终稿需要安全人审");
        }
        return new GatedDraft(repaired.text(), true, SafetyDisposition.REPAIRED);
    }

    private List<SensitiveTerms.Hit> scanCandidate(String text) {
        try {
            return finalDraftGate.scan(text);
        } catch (RuntimeException e) {
            throw new CandidateRejected("候选安全校验无法完成", e);
        }
    }

    // ------------------------------------------------------------------
    // REFINED：Planner -> Writer -> Critic(回路) -> Polisher（含复核）
    // ------------------------------------------------------------------

    private PipelineOutcome runRefined(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                               StageUsage usage, Map<String, Boolean> features, ChapterBudget budget) {
        final int total = 4; // PLANNING + WRITING + CRITIC + POLISHING
        // —— Planner（序号 1）——
        PlanOutcome plan = runPlanning(request, taskId, emitter, usage, total, features);
        return runRefinedWithPlan(request, taskId, emitter, usage, features, budget, plan, total);
    }

    /** REFINED 主干（已持有 Planner 产物；PRECISE 预算降级复用此路径且不重跑 Planner） */
    private PipelineOutcome runRefinedWithPlan(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                       StageUsage usage, Map<String, Boolean> features, ChapterBudget budget,
                                       PlanOutcome plan, int total) {
        // —— Writer -> Critic 闭环（Writer 序号 2，Critic 序号 3）——
        DraftOutcome outcome = runWriterCriticLoop(request, taskId, emitter, usage, plan.outline(), 2, total, features, budget);

        // —— 伏笔记账 + Polisher（序号 4）——
        settleLedger(request, taskId, plan.outline(), outcome.draft());
        // 先求值再或：|| 短路会跳过 Polisher（Planner 降级时正文已写出，润色仍需执行）
        PipelineOutcome selected = runPolishing(request, taskId, emitter, usage, plan.outline(), outcome, budget);
        // 预算降级（L3 跳 Critic/Polisher、L1 关 best-of 等）合并冒泡
        boolean budgetDegraded = budget != null && budget.degraded();
        return selected.withDegradation(plan.degraded() || outcome.degraded() || budgetDegraded);
    }

    // ------------------------------------------------------------------
    // PRECISE：REFINED + Writer 并行双稿择优（设计 11.2）
    // ------------------------------------------------------------------

    private PipelineOutcome runPrecise(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                               StageUsage usage, Map<String, Boolean> features, ChapterBudget budget) {
        final int total = 4;
        boolean degraded = false;

        // —— Planner（序号 1）——
        PlanOutcome plan = runPlanning(request, taskId, emitter, usage, total, features);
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
        // 预算止损（L4）：双稿是成本最贵的路径，开写前先拦（已完成 Planner 产物保留落库）
        guardForGeneration(budget, taskId, "PRECISE 双稿");
        emitter.emitStage(StageEvent.started(StageCode.WRITING, 2, total));
        creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
        WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, plan.outline());
        applyBudgetRagLimit(writerContext, budget);

        // 双稿都过 STREAM 层（M4-E2）：A 稿边写边发，B 稿静默聚合——
        // 若胜出的是 B 稿，其正文同样要"先拦后发"（否则择优回退的整稿重发就是绕过点）
        StreamGuard guardA = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
        StreamGuard guardB = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
        Consumer<String> sinkA = guardA == null ? emitter::emitContent : guardA.guarded(emitter::emitContent);
        Consumer<String> silent = chunk -> { };
        Consumer<String> sinkB = guardB == null ? silent : guardB.guarded(silent);
        Mono<WriterAgent.WriteResult> draftA = Mono.fromCallable(() -> {
                    WriterAgent.WriteResult result = writerAgent.writeVariant(writerContext, 1, sinkA);
                    if (guardA != null) {
                        guardA.flush(emitter::emitContent); // 跨包窗口的尾巴补齐
                    }
                    return result;
                })
                .subscribeOn(PIPELINE_SCHEDULER);
        Mono<WriterAgent.WriteResult> draftB = Mono.fromCallable(() -> {
                    WriterAgent.WriteResult result = writerAgent.writeVariant(writerContext, 2, sinkB);
                    if (guardB != null) {
                        guardB.flush(silent);
                    }
                    return result;
                })
                .subscribeOn(PIPELINE_SCHEDULER);
        WriterAgent.WriteResult resultA;
        WriterAgent.WriteResult resultB;
        try {
            var drafts = Objects.requireNonNull(
                    Mono.zip(draftA, draftB).block(DUAL_DRAFT_TIMEOUT), "并行双稿生成失败");
            resultA = drafts.getT1();
            resultB = drafts.getT2();
        } catch (Exception e) {
            // 双稿并行失败：降级为单稿（标准稿重试机制走 writeWithRetry）。
            // 失败前标准稿可能已流式外发部分内容：先 REVISION 重置客户端内容缓冲再走单稿，避免拼接污染
            // 命中类失败（M4-E2）同样走这条降级路：单稿链路自带"命中即断 + 截断重生成 + 失败即失败"，
            // 因此这里不重复落 STREAM 账（避免同一次拦截被计两次、污染拦截率）。
            if (e instanceof StreamSensitiveHitException hit) {
                log.warn("并行双稿流式命中，降级为单稿重生成: hits={}", FinalDraftGate.describe(hit.hits()));
            }
            log.warn("并行双稿失败，降级为单稿: {}", e.getMessage());
            degraded = true;
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
            WriterAgent.WriteResult single = writeWithRetry(writerContext, emitter, null, null);
            resultA = single;
            resultB = null;
        }

        // —— 双 Critic 择优 ——
        // 预算止损（L4）：超限后连择优评审的钱也不花（A/B 稿正文均已在 artifact，转人工比对）；
        // 预算触顶（L3）：跳过择优评审（与单稿链路同语义：Critic 让路，规则与安全保留）
        guardForGeneration(budget, taskId, "PRECISE 择优评审");
        CriticAgent.ReviewResult reviewA;
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            log.warn("预算触顶（L3）：PRECISE 跳过双 Critic 择优，保序取 A 稿: taskId={}", taskId);
            budget.markDegraded();
            reviewA = degradedPassReview("预算触顶 L3：跳过择优评审，采用 A 稿");
        } else {
            reviewA = reviewDraft(request, taskId, emitter, "CRITIC:A", resultA.text(), plan.outline(), false);
        }
        // ADR-6（v2.0 M3-D2，评审 N1 必改）：convergenceGuard 开启时选优用成对比较（同批评审消除跨调用绝对分漂移），
        // 关闭时保持现状绝对分比较（TIE 取 A 避免抖动）；绝对分仅继续作为通过的门槛判定
        emitter.emitStage(StageEvent.started(StageCode.CRITIC, 3, total));
        creationTaskService.advanceStage(taskId, StageCode.CRITIC.name());
        saveArtifact(taskId, StageCode.WRITING, 1, Map.of("text", resultA.text(), "variant", 1), resultA.tokens());
        usage.addTokens(resultA.tokens());
        CriticAgent.ReviewResult reviewB;
        if (resultB != null && !(budget != null && budget.level().atLeast(BudgetLevel.L3))) {
            reviewB = reviewDraft(request, taskId, emitter, "CRITIC:B", resultB.text(), plan.outline(), false);
            saveArtifact(taskId, StageCode.WRITING, PRECISE_REJECTED_ROUND,
                    Map.of("text", resultB.text(), "variant", 2, "note", "precise-variant-2"), resultB.tokens());
            usage.addTokens(resultB.tokens());
        } else {
            reviewB = null; // 单稿降级 / 预算触顶（L3 评审降级）
        }
        usage.setStages(usage.getStages() + 1);

        boolean bWins = false;
        if (Boolean.TRUE.equals(features.get("convergenceGuard")) && resultB != null && reviewB != null) {
            CriticAgent.CompareResult verdict =
                    compareDrafts(request, usage, plan.outline(), resultA.text(), resultB.text());
            bWins = verdict.bWins();
            saveArtifact(taskId, StageCode.CRITIC, 1,
                    Map.of("pairwise", List.of("A", "B"), "winner", verdict.winner(), "reason", verdict.reason()),
                    verdict.tokens());
        } else {
            bWins = reviewB != null && scoreOf(reviewB.report()) > scoreOf(reviewA.report());
        }
        if (reviewB == null) {
            // B 稿未评审（单稿降级或预算触顶）：无比较基准，保守取 A 稿（与 TIE 保守语义一致）
            bWins = false;
        }
        String selectedDraft = (bWins ? resultB : resultA).text();
        CriticAgent.ReviewResult selectedReview = bWins ? reviewB : reviewA;
        saveArtifact(taskId, StageCode.CRITIC, 1, selectedReview.report(), selectedReview.tokens());
        // 采纳结果落账：双稿对比接口按此判定甲乙稿谁被采用（不依赖 convergenceGuard 开关）
        saveArtifact(taskId, StageCode.CRITIC, PRECISE_WINNER_ROUND, Map.of(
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
                reviewWithRules(request, taskId, selectedDraft, plan.outline(), selectedReview, features);
        long selectedWriteTokens = (bWins ? resultB : resultA).tokens();
        DraftOutcome outcome = rewriteLoop(request, taskId, emitter, usage, plan.outline(),
                writerContext, selectedDraft, selectedWithRules.report(), 2, total, features, selectedWriteTokens, budget);

        // —— 伏笔记账 + Polisher（序号 4）——
        settleLedger(request, taskId, plan.outline(), outcome.draft());
        // 先求值再或：|| 短路会跳过 Polisher（Planner/双稿降级时正文已写出，润色仍需执行）
        PipelineOutcome selected = runPolishing(request, taskId, emitter, usage, plan.outline(), outcome, budget);
        boolean budgetDegraded = budget != null && budget.degraded();
        return selected.withDegradation(degraded || outcome.degraded() || budgetDegraded);
    }

    private static int scoreOf(ReviewReport report) {
        return report.getOverallScore() == null ? 0 : report.getOverallScore();
    }

    // ------------------------------------------------------------------
    // 可复用阶段
    // ------------------------------------------------------------------

    /** Planner 阶段（失败/空产物降级：跳过大纲，Writer 直接吃用户输入，管道不中断） */
    private PlanOutcome runPlanning(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                    StageUsage usage, int total, Map<String, Boolean> features) {
        emitter.emitStage(StageEvent.started(StageCode.PLANNING, 1, total));
        creationTaskService.advanceStage(taskId, StageCode.PLANNING.name());
        // F2 断点续跑（M5-F2）：同任务同输入的 PLANNING 已成功 → 恢复产物不重跑（零重复计费）。
        // 复用条件三重判定：checkpoint 存在 + 输入哈希一致（作者指令未变）+ 产物本体仍在（outline 账本可查）
        if (!request.isPreview() && checkpointService != null && request.getChapterId() != null
                && checkpointService.isResumable(taskId, NODE_PLANNING, planningInputHash(request))) {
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
            PlannerAgent.PlanResult planResult = planDraft(request, taskId, plannerContext);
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
            saveArtifact(taskId, StageCode.PLANNING, 1, outline, planResult.tokens());
            // N3 细纲预审（v2.0 设计 5.1）：仅记录与落档，阻塞决策待人审卡点（B4/M3）
            runOutlineRuleCheck(request, taskId, outline, features);
            // F2：节点成功旁路落账（同输入续跑的复用凭证；失败静默不阻管道）
            markNodeSucceeded(taskId, NODE_PLANNING, planningInputHash(request), planResult.tokens(), null);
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
     *（大纲草案→rulecheck.run 验可行性→修订→收口）；L2 故障/返空走安全网回 L1
     *（现有降级链：Planner 失败→直接续写——上游 try-catch 语义保留）。
     */
    private PlannerAgent.PlanResult planDraft(PipelineRequest request, Long taskId,
                                              PlannerContext plannerContext) {
        if (autonomyProperties != null && plannerL2Gateway != null && taskId != null
                && autonomyProperties.isL2(request.getMode(), AutonomyProperties.NODE_PLANNER,
                request.getAutonomyOverrides())) {
            try {
                PlannerAgent.PlanResult result = plannerL2Gateway.plan(
                        request, plannerContext, taskId, NODE_PLANNING, null);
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

    /**
     * Polisher 阶段（情节不动硬约束 + Critic 复核；复核不过则回退原稿）。
     *
     * 润色内容以**草稿态实时下发**（M5-F3 / B6-2）：STARTED 事件携带 draft=true，
     * 内容边润边发——作者实时看到润色进展；终稿在复核通过 + 定稿 gate 后以
     * REVISION(POLISHING) 事件整体替换客户端缓冲（草稿随时可能被回退，不能直接当保存内容）。
     * 润色流同样过 STREAM 层（M4-E2 对齐：所有生成型输出先拦后发，润色不是监控盲区）。
     */
    private PipelineOutcome runPolishing(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                 StageUsage usage, ChapterOutline outline, DraftOutcome original, ChapterBudget budget) {
        String draft = original.draft();
        // 预算触顶（L3/L4）：Polisher 让路（纯语言层增益，不产生新内容）——
        // 与"生成节点 L4 抛异常"的分层原则：L4 只拦"未产生新正文"的生成（Writer/评审/重写）；
        // 此处正文已完成，跳润色直接出章是最优止损形态（比任务失败对作者更有利）
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            log.warn("预算触顶（L3）：跳过 Polisher，直接采用原稿: taskId={}", taskId);
            budget.markDegraded();
            GatedDraft gated = gateBeforeFinalize(request, taskId, outline, draft);
            if (gated.repaired()) {
                emitter.emitStage(StageEvent.revision(StageCode.WRITING, original.adoptedRound()));
                emitter.emitContent(gated.text());
            }
            return gated.selected(StageCode.WRITING, original.adoptedRound(), original.review(), true);
        }
        // F3 草稿态：STARTED 带 draft=true（前端据此进入"草稿缓冲"呈现，终稿以 REVISION 替换）
        emitter.emitStage(StageEvent.draft(StageCode.POLISHING, 4, 4));
        creationTaskService.advanceStage(taskId, StageCode.POLISHING.name());
        StringBuilder polishBuffer = new StringBuilder();
        // tee：既攒 buffer（复核/gate 用）又实时下发（草稿态）；外面包 STREAM guard（先拦后发）
        StreamGuard polishGuard = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
        java.util.function.Consumer<String> tee = chunk -> {
            polishBuffer.append(chunk);
            emitter.emitContent(chunk);
        };
        Consumer<String> sink = polishGuard == null ? tee : polishGuard.guarded(tee);
        PolisherAgent.PolishResult polishResult;
        try {
            polishResult = polisherAgent.polish(draft, request.getStyle(), sink);
            if (polishGuard != null) {
                polishGuard.flush(emitter::emitContent);
            }
        } catch (StreamSensitiveHitException hit) {
            // 润色流命中：命中词已拦下未下发；润色是增益件——回退原稿（比重生成便宜且原稿已过 Writer 侧 STREAM）
            // 审计记 REWRITE 桶（拦截率分子同口径：发生拦截且成功恢复，处置=截断回退）
            if (streamSafetyGate != null) {
                streamSafetyGate.recordRewrite(request.getBookId(), request.getChapterId(),
                        hit.hits(), hit.partialText().length());
            }
            log.warn("润色流式中置拦截，回退润色前原稿: taskId={}, hits={}",
                    taskId, FinalDraftGate.describe(hit.hits()));
            return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
        } catch (Exception e) {
            log.warn("Polisher 失败，降级采用原稿: {}", e.getMessage());
            // 草稿可能已部分下发：无论发没发过都 REVISION 重置后补发原稿（幂等，客户端缓冲终态一致）
            return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
        }
        try {
            saveArtifact(taskId, StageCode.POLISHING, 1, Map.of("text", polishResult.text()), polishResult.tokens());
            usage.addTokens(polishResult.tokens());
            usage.setStages(usage.getStages() + 1);

            CriticContext verifyContext =
                    contextAssemblyService.assembleCriticContext(request, polishResult.text(), outline);
            CriticAgent.ReviewResult verify = criticAgent.verifyPolish(verifyContext, draft);
            saveArtifact(taskId, StageCode.CRITIC, POLISH_VERIFY_ROUND, verify.report(), verify.tokens());
            usage.addTokens(verify.tokens());
            usage.setStages(usage.getStages() + 1);
            // F2：润色节点旁路落账（输入指纹=润色前原稿；复核未过回退原稿时不上账——未采纳的事实不入账）
            if (verify.report().isApproved()) {
                markNodeSucceeded(taskId, NODE_POLISHING,
                        sha256Of("draft=" + draft), polishResult.tokens() + verify.tokens(), null);
            }
            if (!verify.report().isApproved()) {
                log.warn("Polisher 复核未通过，回退润色前原稿: {}", verify.report().getSummary());
                return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
            }
            // 定稿前安全 gate（M4-E3）：润色终稿定稿前过 gate，修复稿替换润色稿进入下方下发
            GatedDraft gated = gateBeforeFinalize(request, taskId, outline, polishResult.text());
            // 复核通过：REVISION(POLISHING) 重置客户端缓冲（替换草稿态润色内容）后下发润色终稿——
            // 无论 gate 是否修复都整体替换（幂等，客户端终态 = 服务端采纳终稿）
            emitter.emitStage(StageEvent.revision(StageCode.POLISHING, 1));
            emitter.emitContent(gated.text());
            return gated.selected(StageCode.POLISHING, 1, verify.report(), false);
        } catch (Exception e) {
            // 无法确认润色稿通过复核时，用定稿门检查原稿并替换草稿缓冲。
            log.warn("润色复核环节失败，回退润色前原稿: {}", e.getMessage());
            return fallbackToOriginalDraft(request, taskId, emitter, outline, original);
        }
    }

    /** 润色回退：定稿 gate 校验原稿后，REVISION 重置客户端缓冲并补发（草稿态已污染缓冲时恢复一致） */
    private PipelineOutcome fallbackToOriginalDraft(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                            ChapterOutline outline, DraftOutcome original) {
        GatedDraft gated = gateBeforeFinalize(request, taskId, outline, original.draft());
        emitter.emitStage(StageEvent.revision(StageCode.POLISHING, 1));
        emitter.emitContent(gated.text());
        return gated.selected(StageCode.WRITING, original.adoptedRound(), original.review(), true);
    }

    /** 伏笔记账：Planner 声明的 PLANT/RESOLVE + 终稿内联标记（均在终稿采纳后入账） */
    private void settleLedger(PipelineRequest request, Long taskId, ChapterOutline outline, String draft) {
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
        settleProposals(request, taskId);
    }

    /**
     * 正典提案提交门（自主性改造 R3）：终稿采纳后统一裁定 Writer L2 暂存提案
     * （PENDING→ADOPTED 入正典 / REJECTED 生死冲突转作者仲裁）。旁路闭环：
     * 静默容错，失败保持 PENDING 待下次终稿重试，绝不阻断出章。
     * 仅在 Writer L2 生效（L1 路径无提案账，proposalsOf 空集直接跳过——零开销）。
     */
    private void settleProposals(PipelineRequest request, Long taskId) {
        if (request.isPreview() || proposalCommitGate == null || taskId == null || request.getBookId() == null) {
            return;
        }
        try {
            proposalCommitGate.settle(taskId, NODE_WRITING_R1, request.getBookId(), request.getChapterId());
        } catch (Exception e) {
            log.warn("提案提交门异常（保持 PENDING 待重试）: taskId={}, error={}", taskId, e.getMessage());
        }
    }

    /**
     * Writer -> Critic 闭环：单稿首写 + 首审 + 重写回路
     *
     * @param outline      章节大纲（REFINED/PRECISE 由 Planner 产出；STANDARD 为 null）
     * @param writerIndex  Writer 阶段序号（SSE 事件用）
     * @param total        管道阶段总数
     */
    private DraftOutcome runWriterCriticLoop(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                             StageUsage usage, ChapterOutline outline, int writerIndex,
                                             int total, Map<String, Boolean> features, ChapterBudget budget) {
        // —— Writer 首轮 ——
        guardForGeneration(budget, taskId, "Writer 首写"); // 预算止损（L4）：Planner 产物已落库，转人工
        emitter.emitStage(StageEvent.started(StageCode.WRITING, writerIndex, total));
        creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
        WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, outline);
        applyBudgetRagLimit(writerContext, budget); // L1+ 预警：RAG 召回减半
        // F2 第二批：首写断点恢复——同任务同输入的首写已成功且产物仍在 artifact → 恢复成稿不重写。
        // 输入指纹与落账侧完全同构（outline/用户指令），hash 一致即输入未变；产物读回失败回退正常执行
        String writerInputHash = sha256Of("outline=" + outline + "|direct=" + request.getUserInput());
        String resumedDraft = null;
        if (checkpointService != null && checkpointService.isResumable(taskId, NODE_WRITING_R1, writerInputHash)) {
            resumedDraft = loadArtifactText(taskId, StageCode.WRITING, 1);
            if (resumedDraft != null) {
                log.info("断点续跑：恢复 WRITING:1 成稿（不重写，零重复计费）: taskId={}", taskId);
                // SSE 语义：恢复稿不发增量 content（不是正在生成），仅落一次 REVISION 事件供前端重置缓冲
                emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
                emitter.emitContent(resumedDraft);
            }
        }
        WriterAgent.WriteResult writeResult = resumedDraft != null
                ? new WriterAgent.WriteResult(resumedDraft, 0L) // 恢复稿零计费（token 已在首跑入账）
                : writeFirstDraft(request, taskId, emitter, writerContext);
        saveArtifact(taskId, StageCode.WRITING, 1, Map.of("text", writeResult.text()), writeResult.tokens());
        usage.addTokens(writeResult.tokens());
        usage.setStages(usage.getStages() + 1);
        // F2：首写节点旁路落账（输入指纹=大纲；恢复路径 markSucceeded 幂等跳过）
        markNodeSucceeded(taskId, NODE_WRITING_R1, writerInputHash, writeResult.tokens(), resumedDraft != null ? "resumed" : null);

        // —— Critic 首审（N5 规则校验并入：阻塞级 HIGH 违规与 Critic 问题同构参与重写触发）——
        // 预算止损（L4）：连评审的钱也不花（超限 20% 后停笔——正文已在 artifact，转人工）；
        // 预算触顶（L3）：Critic 让路（硬校验与安全防线继续；RuleChecker 在 reviewWithRules 内不受预算影响）
        guardForGeneration(budget, taskId, "Critic 首审");
        emitter.emitStage(StageEvent.started(StageCode.CRITIC, writerIndex + 1, total));
        creationTaskService.advanceStage(taskId, StageCode.CRITIC.name());
        CriticAgent.ReviewResult baseReview;
        if (budget != null && budget.level().atLeast(BudgetLevel.L3)) {
            log.warn("预算触顶（L3）：跳过 Critic 首审（降级），规则校验与安全防线保留: taskId={}", taskId);
            budget.markDegraded();
            baseReview = degradedPassReview("预算触顶 L3：跳过首审（评审降级保护）");
        } else {
            baseReview = reviewDraft(request, taskId, emitter, NODE_CRITIC_R1, writeResult.text(), outline);
        }
        CriticAgent.ReviewResult firstReview =
                reviewWithRules(request, taskId, writeResult.text(), outline, baseReview, features);
        saveArtifact(taskId, StageCode.CRITIC, 1, firstReview.report(), firstReview.tokens());
        usage.addTokens(firstReview.tokens());
        usage.setStages(usage.getStages() + 1);
        // F2：首审节点旁路落账（输入指纹=待审正文；L3 预算跳审不落账——未执行的事实不入账）
        if (baseReview.tokens() > 0) {
            markNodeSucceeded(taskId, NODE_CRITIC_R1,
                    sha256Of("draft=" + writeResult.text()), firstReview.tokens(), null);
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
    private DraftOutcome rewriteLoop(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                     StageUsage usage, ChapterOutline outline, WriterContext writerContext,
                                     String draft, ReviewReport firstReport, int writerIndex, int total,
                                     Map<String, Boolean> features, long baseWriteTokens, ChapterBudget budget) {
        boolean guard = Boolean.TRUE.equals(features.get("convergenceGuard"));
        ReviewReport report = firstReport;
        String bestDraft = draft;
        ReviewReport bestReport = firstReport;
        int adoptedRound = 1;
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
        while (!report.isApproved() && round <= roundsLimit && shouldRewrite(report, round, tightenOnlyHigh)) {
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
            // 循环预算（M3-D3）：修订累计 token 超首写 40% -> 强制出循环（防无限烧钱，不可达 pass 时及时止损）
            if (guard && revisionTokens > REVISION_BUDGET_RATIO * baseWriteTokens) {
                budgetExhausted = true;
                log.warn("修订预算耗尽（累计 {} token / 首写 {} token），强制出循环: taskId={}",
                        revisionTokens, baseWriteTokens, taskId);
                break; // 客户端缓冲已持有当前稿全文（流式外发），无需重置信号
            }
            emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
            creationTaskService.advanceStage(taskId, StageCode.WRITING.name());
            WriterAgent.WriteResult rewriteResult = writeWithRetry(writerContext, emitter, report, draft);
            saveArtifact(taskId, StageCode.WRITING, round + 1,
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
                    reviewWithRules(request, taskId, draft, outline, baseRecheck, features);
            saveArtifact(taskId, StageCode.CRITIC, round + 1, recheck.report(), recheck.tokens());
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
                    adoptedRound = round + 1;
                } else {
                    // 新稿劣于或未胜过历史最优：回滚最优版本并终止循环（LLM 修订不是单调改进算子）
                    rolledBack = true;
                    log.info("修订回滚：新稿未胜过历史最优(采纳轮次 {}), 回滚: taskId={}", adoptedRound, taskId);
                    emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
                    emitter.emitContent(bestDraft);
                    draft = bestDraft;
                    report = bestReport;
                    break;
                }
            } else {
                adoptedRound = round + 1;
            }
            round++;
        }
        if (guard) {
            // 轮次落账（M3-D1）：采纳轮次/回滚/预算/未达标留档；未达标待人审队列（M3-D6/P2 卡点）接管
            saveArtifact(taskId, StageCode.CRITIC, ADOPTED_ROUND, Map.of(
                    "adoptedRound", adoptedRound,
                    "rolledBack", rolledBack,
                    "budgetExhausted", budgetExhausted,
                    "unmet", !report.isApproved()), 0);
        }
        return new DraftOutcome(draft, !report.isApproved(), adoptedRound, rolledBack, report);
    }

    /**
     * 成对比较封装（M3-D2）：判优调用失败保守归 TIE（保持擂主/现状稿）。
     * 判优 token 计入修正预算（usage 与 revisionTokens 均计入）。 
     */
    private CriticAgent.CompareResult compareDrafts(PipelineRequest request, StageUsage usage,
                                                   ChapterOutline outline, String draftA, String draftB) {
        try {
            CriticContext context = contextAssemblyService.assembleCriticContext(request, draftA, outline);
            CriticAgent.CompareResult verdict = criticAgent.compare(context, draftA, draftB);
            usage.addTokens(verdict.tokens());
            return verdict;
        } catch (Exception e) {
            log.warn("成对比较调用失败，保守保持既有稿: {}", e.getMessage());
            return new CriticAgent.CompareResult("TIE", "判优调用失败，保守保持既有稿", 0);
        }
    }

    /**
     * 重写触发规则（设计 3.3）：
     * 存在 HIGH -> 强制重写；仅 MEDIUM -> 附建议重写 1 轮；仅 LOW -> 直接通过。
     * 预算紧缩（L2，M5-F1）：MEDIUM 触发通道关闭——只修致命问题，紧缩期不做打磨性重写。
     */
    private boolean shouldRewrite(ReviewReport report, int round, boolean onlyHigh) {
        if (report.hasHighIssue()) {
            return true;
        }
        return !onlyHigh && report.hasMediumIssue() && round == 1;
    }

    /** 预算触顶时的降级通过报告（approved=true + 降级标注，冒泡 degraded 由 budget.markDegraded 承担） */
    private static CriticAgent.ReviewResult degradedPassReview(String summary) {
        ReviewReport fallback = new ReviewReport();
        fallback.setApproved(true);
        fallback.setOverallScore(7);
        fallback.setSummary(summary);
        return new CriticAgent.ReviewResult(fallback, 0);
    }

    // ------------------------------------------------------------------
    // 确定性规则校验节点（N3/N5，ruleRouting 总闸门控——v2.0 M1-B3）
    // ------------------------------------------------------------------

    /**
     * N5 前置：在 Critic 评审结果上并入规则校验。
     *
     * - ruleRouting 关闭（默认）：原样返回，管道行为与主线完全一致（TC-32 关开关回归）
     * - 阻塞级违规以 Critic Issue 同构形式并入（severity/type/evidence/suggestion），
     *   复用既有 shouldRewrite 分流：HIGH 强制重写、MEDIUM 附建议一轮——不发明新控制流
     * - P6 不可让渡：Critic 故障降级（视为通过）时，阻塞级规则违规仍然强制重写
     *
     * @return 并入规则后的评审结果（token 计 Critic 原值，规则校验为代码组件无 token）
     */
    private CriticAgent.ReviewResult reviewWithRules(PipelineRequest request, Long taskId, String draft,
                                                     ChapterOutline outline, CriticAgent.ReviewResult base,
                                                     Map<String, Boolean> features) {
        if (!Boolean.TRUE.equals(features.get("ruleRouting"))) {
            return base;
        }
        RuleCheckResult rules = runRuleCheck(request, taskId, RuleStage.DRAFT, draft, outline);
        if (rules == null) {
            return base;
        }
        return new CriticAgent.ReviewResult(
                mergeRulesIntoReport(base.report(), rules.getBlocking()), base.tokens());
    }

    /** N3 细纲预审：仅记录与落档（阻塞决策待人审卡点 B4/M3；当前规则集均为 DRAFT 时机，OUTLINE 上下文为接线预留） */
    private void runOutlineRuleCheck(PipelineRequest request, Long taskId, ChapterOutline outline,
                                     Map<String, Boolean> features) {
        if (!Boolean.TRUE.equals(features.get("ruleRouting"))) {
            return;
        }
        runRuleCheck(request, taskId, RuleStage.OUTLINE, null, outline);
    }

    /**
     * 执行规则校验并落档（RULE_CHECK_ROUND=97 区别于 Critic 评审轮次）。
     *
     * @return 校验结果；无已启用规则执行（全 OFF / 时机无匹配）时返回 null——不产生空产物
     */
    private RuleCheckResult runRuleCheck(PipelineRequest request, Long taskId, RuleStage stage,
                                         String draft, ChapterOutline outline) {
        try {
            RuleCheckContext context = RuleCheckContext.of(stage);
            context.setBookId(request.getBookId());
            context.setChapterId(request.getChapterId());
            context.setDraft(draft);
            context.setOutline(outline);
            context.setTargetWordCount(request.getTargetWordCount());
            context.setPov(request.getPov());
            // 叙诡保护区（E5）：只认大纲里作者显式声明（评审 N2），模型自由发挥不算
            context.setUnreliableZone(NarrativeZone.declaresUnreliable(outline));
            // 误报豁免装配（M3-D6）：作者标记过的规则对本书静默；服务缺失/故障容忍为空集
            if (ruleExemptionService != null) {
                try {
                    context.setExemptedRules(ruleExemptionService.listExemptedRules(request.getBookId()));
                } catch (Exception e) {
                    log.warn("豁免清单加载失败（按无豁免继续）: bookId={}", request.getBookId());
                }
                try {
                    // 区间保护（E5）：区间内只告警不阻塞，避免为保叙诡章而整本关规则
                    context.setProtectedRules(ruleExemptionService.listProtectedRules(
                            request.getBookId(), request.getChapterId()));
                } catch (Exception e) {
                    log.warn("保护区清单加载失败（按无保护区继续）: bookId={}", request.getBookId());
                }
            }
            RuleCheckResult result = ruleChecker.check(context);
            if (result.getExecutedRules().isEmpty()) {
                return null;
            }
            if (!result.getShadow().isEmpty()) {
                // 影子态违规：只记录（分级上线观测数据，不参与阻塞）
                log.info("规则影子命中（不阻塞）: taskId={}, shadow={}", taskId, result.getShadow());
            }
            if (!result.getBlocking().isEmpty() || !result.getShadow().isEmpty()) {
                saveArtifact(taskId, StageCode.CRITIC, RULE_CHECK_ROUND,
                        Map.of("stage", stage.name(), "blocking", result.getBlocking(),
                                "shadow", result.getShadow()), 0);
            }
            return result;
        } catch (Exception e) {
            // 规则校验故障不阻断管道（RuleChecker 内已降级单规则，此处兜底整体故障）
            log.warn("规则校验失败（跳过，管道继续）: taskId={}", taskId, e);
            return null;
        }
    }

    /** 阻塞级违规并入 Critic 报告（同构 Issue；HIGH 违规强制 approved=false） */
    private static ReviewReport mergeRulesIntoReport(ReviewReport base, List<RuleViolation> blocking) {
        if (blocking == null || blocking.isEmpty()) {
            return base;
        }
        ReviewReport merged = new ReviewReport();
        merged.setApproved(base.isApproved());
        merged.setOverallScore(base.getOverallScore());
        merged.setSummary(base.getSummary() == null ? "" : base.getSummary());
        List<Issue> issues = base.getIssues() == null ? new ArrayList<>() : new ArrayList<>(base.getIssues());
        boolean anyHigh = false;
        for (RuleViolation violation : blocking) {
            Issue issue = new Issue();
            issue.setSeverity(violation.getSeverity().name());
            issue.setType("WORLD_RULE_" + violation.getRuleId());
            issue.setProblem(violation.getEvidence());
            issue.setEvidence(violation.getEvidence());
            issue.setSuggestion(violation.getSuggestion());
            issues.add(issue);
            anyHigh = anyHigh || violation.getSeverity() == RuleSeverity.HIGH;
        }
        merged.setIssues(issues);
        if (anyHigh) {
            merged.setApproved(false);
        }
        return merged;
    }

    // ------------------------------------------------------------------
    // 定稿前安全 gate（M4-E3，POST 层）
    // ------------------------------------------------------------------

    /**
     * 定稿前安全 gate（设计 4.6 安全三层 POST；P6 安全层不可让渡——不设开关）。
     *
     * 流程：词表扫描 → 无命中（落 PASS 记录，作为拦截率分母）→ 有命中则**修复式改写一次**
     * （命中转成定向修订清单，复用 Writer 修订链路：只改表达、不动情节）→ 复查：
     *   干净   → 采用修复稿（落 REWRITE）
     *   仍命中 → 采用修复稿并进人审队列（落 MANUAL_REVIEW），**不阻断交付**
     *
     * 为什么不硬拒绝：词表只覆盖显式字面命中，硬拒绝的误杀成本由作者承担（评审 P2/D6）；
     * 修复式改写 + 人审队列把"安全 vs 可用"的冲突交给人，而不是让词表替作者做决定。
     * 故障策略：gate 自身异常一律退回原文（宁可放过不可改错），与 Critic/规则校验的降级语义一致。
     *
     * @param outline REFINED/PRECISE 传大纲供修复改写用；STANDARD/FAST 传 null
     */
    private GatedDraft gateBeforeFinalize(PipelineRequest request, Long taskId,
                                          ChapterOutline outline, String draft) {
        if (finalDraftGate == null || draft == null || draft.isBlank()) {
            return new GatedDraft(draft, false, SafetyDisposition.UNVERIFIED);
        }
        boolean preview = request.isPreview();
        try {
            List<SensitiveTerms.Hit> hits = finalDraftGate.scan(draft);
            if (hits.isEmpty()) {
                if (preview) {
                    log.debug("预览定稿 gate 通过（dryRun 不写审计）: bookId={}", request.getBookId());
                } else {
                    finalDraftGate.recordPass(request.getBookId(), request.getChapterId(), draft.length());
                }
                return new GatedDraft(draft, false, SafetyDisposition.PASSED);
            }
            log.warn("定稿前词表命中，进入修复式改写: bookId={}, chapterId={}, hits={}",
                    request.getBookId(), request.getChapterId(), FinalDraftGate.describe(hits));
            WriterContext writerContext = contextAssemblyService.assembleWriterContext(request, outline);
            WriterAgent.WriteResult repaired = writerAgent.rewrite(
                    writerContext, draft, FinalDraftGate.repairReport(hits), 1, chunk -> { });
            List<SensitiveTerms.Hit> recheck = finalDraftGate.scan(repaired.text());
            if (recheck.isEmpty()) {
                if (preview) {
                    log.debug("预览修复式改写命中已清除（dryRun 不写审计）: bookId={}", request.getBookId());
                } else {
                    finalDraftGate.recordRewrite(request.getBookId(), request.getChapterId(), hits,
                            repaired.text().length());
                }
                saveArtifact(taskId, StageCode.WRITING, POST_GATE_ROUND,
                        Map.of("action", FinalDraftGate.ACTION_REWRITE,
                                "hits", FinalDraftGate.describe(hits),
                                "text", repaired.text(),
                                "preview", preview), repaired.tokens());
                return new GatedDraft(repaired.text(), true, SafetyDisposition.REPAIRED);
            }
            // 修复一次仍有命中：照常交付（不阻塞）。正常路径进人审队列；预览只记日志/artifact
            log.warn("修复式改写后仍命中{}: bookId={}, chapterId={}, hits={}",
                    preview ? "（预览 dryRun 不入人审）" : "，转人审队列",
                    request.getBookId(), request.getChapterId(), FinalDraftGate.describe(recheck));
            if (!preview) {
                finalDraftGate.recordManualReview(request.getBookId(), request.getChapterId(), recheck,
                        repaired.text().length());
            }
            saveArtifact(taskId, StageCode.WRITING, POST_GATE_ROUND,
                    Map.of("action", FinalDraftGate.ACTION_MANUAL_REVIEW,
                            "hits", FinalDraftGate.describe(recheck),
                            "text", repaired.text(),
                            "preview", preview), repaired.tokens());
            return new GatedDraft(repaired.text(), true, SafetyDisposition.MANUAL_REVIEW);
        } catch (Exception e) {
            log.warn("定稿前 gate 故障，按原文交付: bookId={}, chapterId={}, cause={}",
                    request.getBookId(), request.getChapterId(), e.getMessage());
            return new GatedDraft(draft, false, SafetyDisposition.UNVERIFIED);
        }
    }

    /** 定稿前 gate 结果：text=进入终稿的正文；repaired=正文是否被替换（调用方需 REVISION 重发） */
    private record GatedDraft(String text, boolean repaired, SafetyDisposition safetyDisposition) {
        PipelineOutcome selected(StageCode stage, int round, ReviewReport review, boolean degraded) {
            String cleaned = com.linpj.novel.create.utils.DraftTextSanitizer.clean(text);
            if (cleaned == null || cleaned.isBlank()) {
                throw new IllegalStateException("未生成有效正文");
            }
            return new PipelineOutcome(new PipelineFinalResult(cleaned, stage.name(), round, review, safetyDisposition),
                    degraded);
        }
    }

    private record PipelineOutcome(PipelineFinalResult result, boolean degraded) {
        PipelineOutcome withDegradation(boolean additionalDegradation) {
            return new PipelineOutcome(result, degraded || additionalDegradation);
        }
    }

    // ------------------------------------------------------------------
    // 阶段执行（含失败策略）
    // ------------------------------------------------------------------

    /**
     * Writer 首写执行（自主性改造 R2a：L2/L1 单点分发——首写位 WRITING:1）。
     *
     * L2 分支（autonomy.enabled + 矩阵命中 + 依赖齐备）：WriterL2Gateway 有界循环
     *（工具取证→提案暂存→收口），内建降级链；L2 故障/返回空走安全网回 L1 现状路径
     * （writeWithRetry 的重试+流式拦截语义保留——L2 试点绝不阻断管道）。
     * 重写轮次与 PRECISE 双稿保持 L1（绞杀者逐步，R2b/R3 再评估）。
     */
    private WriterAgent.WriteResult writeFirstDraft(PipelineRequest request, Long taskId,
                                                    ProgressEmitter emitter, WriterContext writerContext) {
        if (autonomyProperties != null && writerL2Gateway != null && taskId != null
                && autonomyProperties.isL2(request.getMode(), AutonomyProperties.NODE_WRITER,
                request.getAutonomyOverrides())) {
            try {
                WriterAgent.WriteResult result =
                        writerL2Gateway.write(request, writerContext, taskId, NODE_WRITING_R1, emitter);
                if (result != null && result.text() != null && !result.text().isBlank()) {
                    return result;
                }
                log.warn("Writer L2 返回空（安全网回 L1）: taskId={}", taskId);
            } catch (Exception e) {
                log.warn("Writer L2 网关异常（安全网回 L1）: taskId={}, error={}", taskId, e.getMessage());
            }
        }
        return writeWithRetry(writerContext, emitter, null, null);
    }

    /**
     * Writer 执行：失败重试 1 次；再失败则管道失败（设计 4.4）。
     *
     * 首次尝试正常流式外发；重试尝试改为缓冲后一次性下发
     * ——失败尝试已外发的部分内容会污染客户端缓冲，重试成功后必须以 REVISION 事件重置再发完整产出。
     *
     * 中置流式拦截（M4-E2，设计 4.6 STREAM 层）：
     * - 每次尝试的下发都过 {@link StreamGuard}：命中词在**下发前**被拦下（客户端看不到），
     *   随后发 REVISION 作废已下发部分，用"截断点之前的正文 + 定向修订清单"重生成一次；
     * - 重生成后仍命中 / 无可重生成内容：落 STREAM/REJECT 并让任务失败（转人工，不硬塞）
     * —— 安全层的失败必须是显式失败，不能降级成"照发"。
     *
     * @param review 重写轮次携带的问题清单；null 表示首轮写作
     * @param draft  待修订原稿；首轮写作时为 null
     */
    private WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                    ReviewReport review, String draft) {
        return writeWithRetry(context, emitter, review, draft, null, null);
    }

    private WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                    ReviewReport review, String draft, CandidateJournal candidate,
                                                    String node) {
        int attempt = 0;
        int regenerations = 0;
        while (true) {
            final boolean isRetry = attempt > 0;
            StringBuilder retryBuffer = isRetry ? new StringBuilder() : null;
            Consumer<String> downstream = isRetry ? retryBuffer::append : emitter::emitContent;
            StreamGuard guard = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
            Consumer<String> sink = guard == null ? downstream : guard.guarded(downstream);
            int round = Math.max(1, attempt + 1);
            if (candidate != null) {
                candidate.renew();
            }
            try {
                var currentReview = review;
                var currentDraft = draft;
                Supplier<WriterAgent.WriteResult> call = currentReview == null
                        ? () -> writerAgent.write(context, sink)
                        : () -> writerAgent.rewrite(context, currentDraft, currentReview, round, sink);
                var result = candidate == null ? call.get()
                        : candidate.model(regenerations == 0 ? node : node + ":STREAM_REPAIR", call);
                if (guard != null) {
                    guard.flush(downstream); // 尾巴补齐（跨包窗口留下的未下发字符）
                }
                if (isRetry) {
                    // 重试成功：REVISION 事件重置客户端缓冲（抹去失败尝试的部分内容）后下发完整产出
                    emitter.emitStage(StageEvent.revision(StageCode.WRITING, attempt + 1));
                    emitter.emitContent(result.text());
                }
                return result;
            } catch (StreamSensitiveHitException hit) {
                if (streamSafetyGate == null || regenerations >= MAX_STREAM_REGENERATIONS) {
                    if (streamSafetyGate != null) {
                        streamSafetyGate.recordReject(context.getBookId(), context.getChapterId(),
                                hit.hits(), hit.partialText().length());
                    }
                    log.warn("流式中置拦截无法恢复（已重生成 {} 次），任务失败: hits={}",
                            regenerations, FinalDraftGate.describe(hit.hits()));
                    if (candidate != null) {
                        throw new CandidateRejected("候选正文触发流式安全拦截", hit);
                    }
                    throw hit;
                }
                regenerations++;
                streamSafetyGate.recordRewrite(context.getBookId(), context.getChapterId(),
                        hit.hits(), hit.partialText().length());
                log.warn("流式中置拦截：命中即断，截断重生成（第 {} 次）: hits={}",
                        regenerations, FinalDraftGate.describe(hit.hits()));
                // REVISION 作废客户端已收到的部分（与择优回退/重写轮次同一协议语义，前端无需改动）
                emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
                // 截断重生成：以已下发正文为原稿 + 与 POST 层同一份"只改表达"的修复指令
                draft = hit.partialText(); // 可能为空串：此时等价于"带避雷清单重写"，仍走同一修订链路
                review = FinalDraftGate.repairReport(hit.hits());
                attempt = 0; // 本次不计入普通失败重试次数
            } catch (Exception e) {
                if (candidate != null) {
                    throw e;
                }
                attempt++;
                if (attempt > 1) {
                    throw e; // 重试 1 次仍失败：管道失败
                }
                log.warn("Writer 调用失败，重试第 {} 次: {}", attempt, e.getMessage());
            }
        }
    }

    /**
     * Critic 执行（自主性改造 R1a：L2/L1 单点分发）。
     *
     * L2 分支（autonomy.enabled + REFINED/PRECISE 矩阵命中 + 依赖齐备）：CriticL2Gateway
     * 有界循环（工具取证→收口），内建降级链（预算型→L1 / 契约型→降级报告转人审）；
     * L2 故障安全网回 L1 现状调用（L2 试点绝不阻断管道——与 Critic 故障降级同哲学）。
     * 其余情形：L1 现状逻辑逐字节不变。
     */
    private CriticAgent.ReviewResult reviewDraft(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                                 String criticNodeId, String draft, ChapterOutline outline) {
        return reviewDraft(request, taskId, emitter, criticNodeId, draft, outline, true);
    }

    /**
     * @param announceReview 是否即时下发 REVIEW 事件。PRECISE 双稿会评审两遍，
     *                       只在最终采纳稿确定后下发一次，避免乙稿分数覆盖甲稿
     */
    private CriticAgent.ReviewResult reviewDraft(PipelineRequest request, Long taskId, ProgressEmitter emitter,
                                                 String criticNodeId, String draft, ChapterOutline outline,
                                                 boolean announceReview) {
        CriticContext criticContext = contextAssemblyService.assembleCriticContext(request, draft, outline);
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
                    return reviewed;
                }
            } catch (Exception e) {
                log.warn("Critic L2 网关异常（安全网回 L1）: taskId={}, node={}, error={}",
                        taskId, criticNodeId, e.getMessage());
            }
        }
        CriticAgent.ReviewResult result = reviewDraftL1(criticContext);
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

    // ------------------------------------------------------------------
    // 伏笔记账与产物落库
    // ------------------------------------------------------------------

    /**
     * 终稿采纳后结算伏笔账本：正文内联 <!--plot:--> 标记（大纲外新伏笔）入账。
     * 幂等（同描述已存在则跳过），失败不中断管道。
     */
    private void settlePlotLedger(PipelineRequest request, String draft) {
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

    /** 阶段产物实时落库（异常中断后产物仍在，支持基于 last artifact 续跑——阶段三接口预留） */
    private void saveArtifact(Long taskId, StageCode stage, int round, Object artifact, long tokens) {
        if (artifact == null) {
            // artifact 列为 JSONB NOT NULL：空产物直接跳过，避免约束违反导致的无效落库
            log.debug("阶段产物为空，跳过落库: taskId={}, stage={}, round={}", taskId, stage, round);
            return;
        }
        try {
            CreationStageArtifact record = new CreationStageArtifact();
            record.setTaskId(taskId);
            record.setStage(stage.name());
            record.setRound(round);
            record.setArtifact(cleanArtifact(artifact));
            record.setTokens((int) Math.min(Integer.MAX_VALUE, tokens));
            record.setElapsedMs(0L);
            artifactMapper.insert(record);
        } catch (Exception e) {
            // 埋点落库失败不中断管道，仅记录日志
            log.error("阶段产物落库失败: taskId={}, stage={}", taskId, stage, e);
        }
    }

    /** 阶段产物落库前剥离内部标记（异步任务终稿取回也走这里）。 */
    private static Object cleanArtifact(Object artifact) {
        if (artifact instanceof String text) {
            return com.linpj.novel.create.utils.DraftTextSanitizer.clean(text);
        }
        if (artifact instanceof java.util.Map<?, ?> map && map.get("text") instanceof String text) {
            java.util.Map<String, Object> copy = new java.util.LinkedHashMap<>();
            map.forEach((key, value) -> copy.put(String.valueOf(key), value));
            copy.put("text", com.linpj.novel.create.utils.DraftTextSanitizer.clean(text));
            return copy;
        }
        return artifact;
    }

    /**
     * 读回最近一次阶段产物的文本字段（F2 第二批：Writer 成稿断点恢复）。
     * 兼容两种 artifact 形态：{"text": "..."}（写作产物）与纯字符串。
     * @return 无产物/结构不符/通道故障时返回 null（调用方回退正常执行——宁可重做）
     */
    private String loadArtifactText(Long taskId, StageCode stage, int round) {
        try {
            CreationStageArtifact record = artifactMapper.selectOne(
                    new LambdaQueryWrapper<CreationStageArtifact>()
                            .eq(CreationStageArtifact::getTaskId, taskId)
                            .eq(CreationStageArtifact::getStage, stage.name())
                            .eq(CreationStageArtifact::getRound, round)
                            .orderByDesc(CreationStageArtifact::getId)
                            .last("LIMIT 1"));
            if (record == null || record.getArtifact() == null) {
                return null;
            }
            Object artifact = record.getArtifact();
            if (artifact instanceof java.util.Map<?, ?> map && map.get("text") != null) {
                return String.valueOf(map.get("text"));
            }
            if (artifact instanceof String text && !text.isBlank()) {
                return text;
            }
            return null;
        } catch (Exception e) {
            log.warn("阶段产物读回失败（按无产物处理，回退重写）: taskId={}, stage={}, error={}",
                    taskId, stage, e.getMessage());
            return null;
        }
    }

    private void validate(PipelineRequest request) {
        if (request.isPreview() && (request.getUserInput() == null || request.getUserInput().isBlank())) {
            request.setUserInput("请基于本书世界观、人物与前情，生成新章节的章名、简介与正文草稿。");
        }
        if (request.getMode() == null) {
            request.setMode(CreationMode.FAST);
        }
        if (request.getMaxRewriteRounds() < 1) {
            request.setMaxRewriteRounds(1);
        }
        // 重写轮数硬上限 3：止损线不因入参放开
        request.setMaxRewriteRounds(Math.min(3, request.getMaxRewriteRounds()));
    }

    /**
     * 运行时机制开关快照（v2.0 设计 7.1：开关状态记进实验数据行）。
     * 部署默认 + 请求级覆盖的合并结果随任务落 creation_task.params——
     * 每条实验数据自带分组标签，避免后期分不清哪条数据是哪组。
     */
    private Map<String, Object> featureSnapshot(PipelineRequest request) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("mode", request.getMode().name());
        snapshot.put("maxRewriteRounds", request.getMaxRewriteRounds());
        // 预览任务打标：书级预算聚合按此键排除，成本账本仍照常入账
        if (request.isPreview()) {
            snapshot.put("preview", true);
        }
        snapshot.put("features", pipelineFeatures.merged(request.getFeatures()));
        // R0 自主性快照：仅 enabled 时落 params（OFF = params 逐字节现状，基线 diff 安全）。
        // E5 分组自变量 = 该快照（enabled + 节点级 level/maxSteps/tokenBudget）——
        // 实验行自带分组标签，不依赖事后回忆（方案 §11.5）
        if (autonomyProperties != null && autonomyProperties.isEnabled()) {
            snapshot.put("autonomy", autonomyProperties.snapshot(request.getMode(),
                    request.getAutonomyOverrides()));
        }
        return snapshot;
    }

    /** 闭环产出：终稿 + 是否降级 */
    private record DraftOutcome(String draft, boolean degraded, int adoptedRound, boolean rolledBack,
                                ReviewReport review) {
    }

    /** Planner 阶段产出：大纲 + 是否降级 */
    private record PlanOutcome(ChapterOutline outline, boolean degraded) {
    }
}
