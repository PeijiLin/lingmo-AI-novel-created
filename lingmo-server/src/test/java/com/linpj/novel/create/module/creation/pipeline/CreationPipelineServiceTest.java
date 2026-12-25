package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PlannerAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.pojo.CreationStageArtifact;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.NarrativeMode;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult.SafetyDisposition;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckContext;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckResult;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts;
import com.linpj.novel.create.module.worldstate.rule.RuleSeverity;
import com.linpj.novel.create.module.worldstate.rule.RuleStage;
import com.linpj.novel.create.module.worldstate.rule.RuleViolation;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 编排器状态机单元测试（设计 4.4 失败策略 + 3.3 重写触发规则）
 *
 * runAsync 为同步执行路径（丢弃式发射器），用于验证调用拓扑与降级语义；
 * run 为 SSE 异步路径，用于验证事件协议（stage/content/REVISION/回退）。
 *
 * @author HL
 */
@ExtendWith(MockitoExtension.class)
class CreationPipelineServiceTest {

    @Mock private WriterAgent writerAgent;
    @Mock private CriticAgent criticAgent;
    @Mock private PlannerAgent plannerAgent;
    @Mock private PolisherAgent polisherAgent;
    @Mock private CreationTaskService creationTaskService;
    @Mock private CreationStageArtifactMapper artifactMapper;
    @Mock private ContextAssemblyService contextAssemblyService;
    @Mock private PlotThreadService plotThreadService;
    @Mock private ChapterOutlineStoreService outlineStoreService;
    @Mock private CreationEventProducer creationEventProducer;
    @Mock private RuleChecker ruleChecker;
    @Mock private com.linpj.novel.create.module.worldstate.service.RuleExemptionService ruleExemptionService;
    @Mock private com.linpj.novel.create.module.creation.security.SafetyAuditService safetyAudit;

    private CreationPipelineService service;
    private final com.linpj.novel.create.common.config.properties.PipelineFeatures pipelineFeatures =
            new com.linpj.novel.create.common.config.properties.PipelineFeatures();

    @BeforeEach
    void setUp() {
        service = new CreationPipelineService(writerAgent, criticAgent, plannerAgent,
                polisherAgent, creationTaskService, artifactMapper, contextAssemblyService,
                plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService,
                null, null, new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties(),
                null, null, null, null, null, null, null);
    }

    // ------------------------------------------------------------------
    // 构造工具
    // ------------------------------------------------------------------

    private PipelineRequest request(CreationMode mode) {
        PipelineRequest r = new PipelineRequest();
        r.setBookId(1L);
        r.setChapterId(10L);
        r.setUserInput("写一段夜色");
        r.setMode(mode);
        r.setMaxRewriteRounds(2);
        return r;
    }

    private ReviewReport report(boolean approved, int score, Issue... issues) {
        ReviewReport report = new ReviewReport();
        report.setApproved(approved);
        report.setOverallScore(score);
        report.setSummary("审查");
        report.setIssues(new ArrayList<>(List.of(issues)));
        return report;
    }

    private Issue issue(String severity, String type) {
        Issue i = new Issue();
        i.setSeverity(severity);
        i.setType(type);
        i.setProblem("问题");
        i.setEvidence("原文引用");
        i.setSuggestion("建议");
        return i;
    }

    private ChapterOutline outline() {
        ChapterOutline o = new ChapterOutline();
        o.setChapterTitle("第一章");
        Scene scene = new Scene();
        scene.setLocation("城墙");
        scene.setConflict("围城");
        scene.setOutcome("突围");
        o.setScenes(List.of(scene));
        o.setCharacterIds(List.of(1L, 2L));
        return o;
    }

    private void stubWriterContext() {
        WriterContext ctx = new WriterContext();
        ctx.setBookId(1L);
        when(contextAssemblyService.assembleWriterContext(any(), any())).thenReturn(ctx);
    }

    private void stubCriticContext() {
        when(contextAssemblyService.assembleCriticContext(any(), anyString(), any()))
                .thenReturn(new CriticContext());
    }

    private void stubPlannerContext() {
        when(contextAssemblyService.assemblePlannerContext(any())).thenReturn(new PlannerContext());
    }

    /** 订阅 run() 的 SSE 流并等待管道跑完，返回事件序列 */
    private List<ServerSentEvent<String>> runAndCollect(PipelineRequest req) throws Exception {
        return runAndCollect(service, req);
    }

    private List<ServerSentEvent<String>> runAndCollect(CreationPipelineService svc, PipelineRequest req)
            throws Exception {
        CopyOnWriteArrayList<ServerSentEvent<String>> sink = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        svc.run(req).subscribe(sink::add, t -> latch.countDown(), latch::countDown);
        assertTrue(latch.await(60, TimeUnit.SECONDS), "SSE 事件流未在限时内结束");
        return sink;
    }

    private static final Type STRING_MAP = new TypeToken<Map<String, String>>() {
    }.getType();

    /** 装好 E3 定稿 gate 的服务实例（词表用生产基线，审计打桩） */
    private CreationPipelineService serviceWithGate() {
        com.linpj.novel.create.module.creation.security.FinalDraftGate gate = new com.linpj.novel.create.module.creation.security.FinalDraftGate(
                new com.linpj.novel.create.module.creation.security.SensitiveTerms(), safetyAudit);
        return new CreationPipelineService(writerAgent, criticAgent, plannerAgent, polisherAgent,
                creationTaskService, artifactMapper, contextAssemblyService, plotThreadService,
                outlineStoreService, creationEventProducer, pipelineFeatures, ruleChecker,
                ruleExemptionService, gate, null,
                new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties(),
                null, null, null, null, null, null, null);
    }

    private static List<StageEvent> stageEvents(List<ServerSentEvent<String>> events) {
        return events.stream()
                .filter(e -> "stage".equals(e.event()))
                .map(e -> JsonUtil.fromJson(e.data(), StageEvent.class))
                .toList();
    }

    private static List<String> contentTexts(List<ServerSentEvent<String>> events) {
        return events.stream()
                .filter(e -> "content".equals(e.event()))
                .map(e -> JsonUtil.<Map<String, String>>fromJson(e.data(), STRING_MAP).get("text"))
                .toList();
    }

    // ------------------------------------------------------------------
    // FAST：Writer 单链路
    // ------------------------------------------------------------------

    @Test
    void fastModeIsWriterOnly() {
        stubWriterContext();
        when(writerAgent.write(any(), any()))
                .thenReturn(new WriterAgent.WriteResult("正文", 100L));

        service.runAsync(1L, request(CreationMode.FAST));

        verify(writerAgent, times(1)).write(any(), any());
        verify(criticAgent, never()).review(any());
        verify(plannerAgent, never()).plan(any());
        verify(polisherAgent, never()).polish(anyString(), any(), any(), any());
        verify(plotThreadService).extractInlinePlotMarks("正文");
        verify(creationTaskService).completeTask(eq(1L), eq(false), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // STANDARD：Writer + Critic 闭环
    // ------------------------------------------------------------------

    @Test
    void standardApprovedOnFirstReviewSkipsRewrite() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));

        service.runAsync(2L, request(CreationMode.STANDARD));

        verify(writerAgent, times(1)).write(any(), any());
        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(criticAgent, times(1)).review(any());
        verify(creationTaskService).completeTask(eq(2L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void highIssueForcesRewriteUntilApproved() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(writerAgent.rewrite(any(), eq("d1"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 120L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 6, issue("HIGH", "PLOT_HOLE")), 40L))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 8), 45L));

        service.runAsync(3L, request(CreationMode.STANDARD));

        verify(writerAgent, times(1)).write(any(), any());
        verify(writerAgent, times(1)).rewrite(any(), eq("d1"), any(), eq(1), any());
        verify(criticAgent, times(2)).review(any());
        verify(creationTaskService).completeTask(eq(3L), eq(false), anyInt(), anyLong(),
                argThat(result -> "d2".equals(result.text()) && result.round() == 2));
    }

    // ------------------------------------------------------------------
    // N5 规则校验接入（v2.0 M1-B3，ruleRouting 总闸门控）
    // ------------------------------------------------------------------

    /** TC-32：ruleRouting 默认关闭（请求不带覆盖）= 主线行为，规则校验器零调用 */
    @Test
    void ruleRoutingOffKeepsBaselineBehavior() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));

        service.runAsync(21L, request(CreationMode.STANDARD));

        verify(ruleChecker, never()).check(any());
        verify(writerAgent, times(1)).write(any(), any());
        verify(creationTaskService).completeTask(eq(21L), eq(false), anyInt(), anyLong(), any());
    }

    /** 开关开启 + ACTIVE 规则 HIGH 违规：即使 Critic 通过也强制重写（P6：硬校验不让位） */
    @Test
    void ruleRoutingOnBlockingHighForcesRewrite() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(writerAgent.rewrite(any(), eq("d1"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 120L));
        // Critic 两次都直判通过：重写完全由规则驱动
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(ruleChecker.check(any()))
                .thenReturn(ruleResult(withBlocking("RC-01", RuleSeverity.HIGH)))
                .thenReturn(ruleResult(null));

        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("ruleRouting", true));
        service.runAsync(22L, req);

        verify(ruleChecker, times(2)).check(any());
        verify(writerAgent, times(1)).rewrite(any(), eq("d1"), any(), eq(1), any());
        // 第二轮规则通过 + Critic 通过 -> 不降级出章
        verify(creationTaskService).completeTask(eq(22L), eq(false), anyInt(), anyLong(), any());
    }

    /** 影子态规则违规：只记录不阻塞（分级上线观测语义） */
    @Test
    void ruleRoutingOnShadowViolationDoesNotBlock() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        RuleCheckResult shadowResult = ruleResult(null);
        shadowResult.addShadow(RuleViolation.of("RC-12", RuleSeverity.MEDIUM, RuleStage.DRAFT,
                "叙述层出现第一人称标记", "检查叙述视角", true));
        when(ruleChecker.check(any())).thenReturn(shadowResult);

        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("ruleRouting", true));
        service.runAsync(23L, req);

        verify(ruleChecker, times(1)).check(any());
        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(creationTaskService).completeTask(eq(23L), eq(false), anyInt(), anyLong(), any());
    }

    /** 规则通道整体故障：降级跳过（管道照常出章） */
    @Test
    void ruleCheckerFailureDoesNotBreakPipeline() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(ruleChecker.check(any())).thenThrow(new IllegalStateException("规则引擎故障"));

        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("ruleRouting", true));
        service.runAsync(24L, req);

        verify(creationTaskService).completeTask(eq(24L), eq(false), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // 收敛控制器（v2.0 M3-D1/D2/D3，convergenceGuard 开关门控）
    // ------------------------------------------------------------------

    /** TC-开关回归：guard 关闭（默认）时判优通道零调用——绝对分现状路径 */
    @Test
    void convergenceGuardOffNeverCallsCompare() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(false, 5, issue("MEDIUM", "TIMELINE")), 40L));
        when(writerAgent.rewrite(any(), anyString(), any(), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 120L));

        service.runAsync(31L, request(CreationMode.STANDARD));

        verify(criticAgent, never()).compare(any(), anyString(), anyString());
        verify(writerAgent, times(1)).rewrite(any(), anyString(), any(), anyInt(), any());
    }

    /** M3-D2：guard 开启时 PRECISE 择优走成对比较（ADR-6：绝对分只做门槛） */
    @Test
    void precisePairwiseSelectionUnderConvergenceGuard() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.writeVariant(any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("标准稿", 100L));
        when(writerAgent.writeVariant(any(), eq(2), any()))
                .thenReturn(new WriterAgent.WriteResult("变体稿", 110L));
        // 两稿绝对分相同（旧绝对分路径必取 A）：成对比较判 B 胜
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 8), 42L));
        when(criticAgent.compare(any(), eq("标准稿"), eq("变体稿")))
                .thenReturn(new CriticAgent.CompareResult("B", "变体稿因果更顺", 6L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        PipelineRequest req = request(CreationMode.PRECISE);
        req.setFeatures(Map.of("convergenceGuard", true));
        List<ServerSentEvent<String>> events = runAndCollect(req);

        // 择优由成对比较驱动（同分也能分出胜者）：变体稿胜出
        verify(criticAgent).compare(any(), eq("标准稿"), eq("变体稿"));
        assertTrue(contentTexts(events).stream().anyMatch(t -> t != null && t.contains("变体稿"))
                        || contentTexts(events).contains("变体稿"),
                "变体稿胜出应下发到内容流");
        // 采纳记录落档（D1）：首轮通过 adoptedRound=1，无回滚
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) ->
                a.getRound() == 96 && a.getStage().equals("CRITIC")));
    }

    /** M3-D2：新稿劣于历史最优 -> 回滚最优版本并终止循环（LLM 修订非单调改进算子） */
    @Test
    void convergenceGuardOnRollsBackToBestDraftWhenRevisionWorse() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("首稿", 1000L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 6, issue("HIGH", "PLOT_HOLE")), 40L))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 6, issue("HIGH", "PLOT_HOLE")), 40L));
        when(writerAgent.rewrite(any(), eq("首稿"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("劣化稿", 200L));
        // 新稿（挑战者 A=劣化稿）未胜过擂主（B=首稿）：TIE/B 均触发回滚
        when(criticAgent.compare(any(), eq("劣化稿"), eq("首稿")))
                .thenReturn(new CriticAgent.CompareResult("B", "首稿因果更完整", 6L));

        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("convergenceGuard", true));
        service.runAsync(32L, req);

        // 仅一轮重写即回滚出循环
        verify(writerAgent, times(1)).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) -> a.getRound() == 96
                && a.getStage().equals("CRITIC")
                && a.getArtifact() != null
                && a.getArtifact().toString().contains("rolledBack")));
        // 回滚后仍未达标：degraded 出章
        verify(creationTaskService).completeTask(eq(32L), eq(true), anyInt(), anyLong(), any());
    }

    /** M3-D3：修订累计 token 超首写 40% -> 强制出循环（止损） */
    @Test
    void convergenceGuardOnBudgetExhaustionStopsLoop() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 6, issue("HIGH", "PLOT_HOLE")), 20L))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 6, issue("HIGH", "PLOT_HOLE")), 20L));
        when(writerAgent.rewrite(any(), anyString(), any(), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 90L)); // 90+20 > 40%×100
        // 每轮新稿都胜过最优（走完整轮次路径，不触发回滚）
        when(criticAgent.compare(any(), anyString(), anyString()))
                .thenReturn(new CriticAgent.CompareResult("A", "新稿更优", 5L));

        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("convergenceGuard", true));
        req.setMaxRewriteRounds(3); // 轮次上限本可 3 轮
        service.runAsync(33L, req);

        // 预算在第 2 轮开始前耗尽：只有 1 次重写
        verify(writerAgent, times(1)).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) -> a.getRound() == 96
                && a.getArtifact() != null
                && a.getArtifact().toString().contains("budgetExhausted")));
        verify(creationTaskService).completeTask(eq(33L), eq(true), anyInt(), anyLong(), any());
    }

    /** M3-D6：作者标记误报的规则经豁免装配后完全静默（规则对该书不生效） */
    @Test
    void exemptedRuleIsSilentInPipeline() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        RuleCheckResult blocking = new RuleCheckResult();
        blocking.markExecuted("RC-01");
        blocking.addBlocking(withBlocking("RC-01", RuleSeverity.HIGH));
        when(ruleChecker.check(any())).thenReturn(blocking);
        when(ruleExemptionService.listExemptedRules(1L)).thenReturn(java.util.Set.of("RC-01"));

        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("ruleRouting", true));
        service.runAsync(34L, req);

        // 豁免规则在 RuleCheckContext 中被剔除：RuleChecker 收到的 context 不含该规则
        verify(ruleChecker).check(argThat((RuleCheckContext ctx) ->
                ctx.getExemptedRules() != null && ctx.getExemptedRules().contains("RC-01")));
        // mocked ruleChecker 返回阻塞但不影响断言目标（豁免判定在 RuleChecker 内部，此处验装配）
    }

    /**
     * M4-E5：叙诡保护区装配——大纲显式 UNRELIABLE 场景 + 章节区间保护都要进 RuleCheckContext。
     * 保护区判定本身在 RuleChecker/NarrativeZone 单测覆盖，此处只验"管线确实把保护区交下去了"
     * （漏装配是本任务最容易出的回归：规则照样阻塞，作者只能整本关规则）。
     */
    @Test
    void unreliableZoneAndRangeProtectionReachRuleContext() {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        ChapterOutline unreliable = outline();
        Scene reveal = new Scene();
        reveal.setLocation("灵堂");
        reveal.setConflict("主角自述与事实冲突");
        reveal.setOutcome("读者被引向错误结论");
        reveal.setNarrativeMode(NarrativeMode.UNRELIABLE);
        unreliable.setScenes(List.of(unreliable.getScenes().get(0), reveal));
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(unreliable, 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("叙诡章正文", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));
        when(ruleChecker.check(any())).thenReturn(ruleResult(null));
        when(ruleExemptionService.listProtectedRules(1L, 10L)).thenReturn(java.util.Set.of("RC-01"));

        PipelineRequest req = request(CreationMode.REFINED);
        req.setFeatures(Map.of("ruleRouting", true));
        service.runAsync(35L, req);

        verify(ruleChecker, atLeastOnce()).check(argThat((RuleCheckContext ctx) ->
                ctx.getChapterId() != null && ctx.getChapterId() == 10L
                        && ctx.isUnreliableZone()
                        && ctx.getProtectedRules() != null && ctx.getProtectedRules().contains("RC-01")));
    }

    /** 构造规则校验结果（executedRules 非空代表规则确有执行） */    private RuleCheckResult ruleResult(RuleViolation blocking) {
        RuleCheckResult result = new RuleCheckResult();
        result.markExecuted("RC-FAKE");
        if (blocking != null) {
            result.addBlocking(blocking);
        }
        return result;
    }

    private RuleViolation withBlocking(String ruleId, RuleSeverity severity) {
        return RuleViolation.of(ruleId, severity, RuleStage.DRAFT, "死人出场且无复活设定", "局部重写该场景", false);
    }

    @Test
    void rewriteStopsAtMaxRoundsAndMarksDegraded() {
        stubWriterContext();
        stubCriticContext();
        // 首写 token 充足（40% 修订预算上限不触发），验证 maxRewriteRounds=2 的轮次止损
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 1000L));
        when(writerAgent.rewrite(any(), anyString(), any(), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 120L))
                .thenReturn(new WriterAgent.WriteResult("d3", 130L));
        ReviewReport high = report(false, 5, issue("HIGH", "PLOT_HOLE"));
        when(criticAgent.review(any())).thenReturn(
                new CriticAgent.ReviewResult(high, 40L),
                new CriticAgent.ReviewResult(high, 41L),
                new CriticAgent.ReviewResult(high, 42L));

        service.runAsync(4L, request(CreationMode.STANDARD));

        // 1 首写 + 2 重写（maxRewriteRounds=2 止损），终稿取最后一稿
        verify(writerAgent, times(1)).write(any(), any());
        verify(writerAgent, times(2)).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(criticAgent, times(3)).review(any());
        verify(creationTaskService).completeTask(eq(4L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void mediumOnlyRewritesExactlyOneRound() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(writerAgent.rewrite(any(), eq("d1"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 120L));
        ReviewReport medium = report(false, 6, issue("MEDIUM", "TIMELINE"));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(medium, 40L))
                .thenReturn(new CriticAgent.ReviewResult(medium, 41L));

        service.runAsync(5L, request(CreationMode.STANDARD));

        // 仅 MEDIUM 只重写 1 轮（第二轮 shouldRewrite 为 false），仍未通过则降级
        verify(writerAgent, times(1)).rewrite(any(), eq("d1"), any(), eq(1), any());
        verify(writerAgent, never()).rewrite(any(), eq("d2"), any(), eq(2), any());
        verify(creationTaskService).completeTask(eq(5L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void lowOnlyApprovedPassesDirectly() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9, issue("LOW", "STYLE_DRIFT")), 40L));

        service.runAsync(6L, request(CreationMode.STANDARD));

        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(creationTaskService).completeTask(eq(6L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void criticFailureDegradesToApproved() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenThrow(new RuntimeException("网关超时"));

        service.runAsync(7L, request(CreationMode.STANDARD));

        // 宁可放过不可改错：Critic 失败视为通过，不触发重写
        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(creationTaskService).completeTask(eq(7L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void writerHardFailureFailsPipeline() {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenThrow(new RuntimeException("模型无响应"));

        service.runAsync(8L, request(CreationMode.FAST));

        // 重试 1 次仍失败 -> 管道失败
        verify(writerAgent, times(2)).write(any(), any());
        verify(creationTaskService).failTask(eq(8L), contains("模型无响应"));
        verify(creationTaskService, never()).completeTask(any(), anyBoolean(), any(), any(), any());
    }

    // ------------------------------------------------------------------
    // REFINED：Planner + Writer + Critic + Polisher
    // ------------------------------------------------------------------

    @Test
    void plannerExceptionDegradesToDirectWrite() {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenThrow(new RuntimeException("解析失败"));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        service.runAsync(9L, request(CreationMode.REFINED));

        verify(contextAssemblyService).assembleWriterContext(any(), isNull());
        verify(outlineStoreService, never()).saveOutline(any(), any(), any());
        verify(creationTaskService).completeTask(eq(9L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void plannerNullOutlineMarksDegradedAndSkipsArtifact() {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(null, 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        service.runAsync(10L, request(CreationMode.REFINED));

        // 空大纲：不落 outline、不入库 PLANNING 产物（JSONB NOT NULL 保护）、标记降级
        verify(outlineStoreService, never()).saveOutline(any(), any(), any());
        verify(artifactMapper, never()).insert(argThat(
                (CreationStageArtifact a) -> "PLANNING".equals(a.getStage())));
        verify(creationTaskService).completeTask(eq(10L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void refinedHappyPathEmitsPolishedText() throws Exception {
        ChapterOutline outline = outline();
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline, 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.REFINED));

        verify(outlineStoreService).saveOutline(eq(1L), eq(10L), eq(outline));
        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("润色终稿"), "复核通过后应下发润色终稿");
        List<StageEvent> stages = stageEvents(events);
        assertTrue(stages.stream().anyMatch(s -> "PLANNING".equals(s.getCode()) && "STARTED".equals(s.getStatus())));
        assertTrue(stages.stream().anyMatch(s -> "POLISHING".equals(s.getCode()) && "STARTED".equals(s.getStatus())));
        // 复核通过：下发终稿前也必须 REVISION(POLISHING) 重置缓冲，避免原稿与终稿在 content 流拼接重复
        assertTrue(stages.stream().anyMatch(s ->
                        "POLISHING".equals(s.getCode()) && "REVISION".equals(s.getStatus())),
                "润色通过下发终稿前应发送 POLISHING REVISION 重置信号");
        StageEvent completed = stages.stream()
                .filter(s -> "COMPLETED".equals(s.getCode())).findFirst().orElseThrow();
        assertFalse(Boolean.TRUE.equals(completed.getDegraded()), "全链路通过不应降级");
        assertNotNull(completed.getUsage());
        assertTrue(completed.getUsage().getTotalTokens() > 0);
    }

    @Test
    void polishVerifyFailedRollsBackToOriginalDraft() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("被污染的润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 5, issue("HIGH", "PLOT_HOLE")), 30L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.REFINED));

        // 复核不过：REVISION(POLISHING) 重置缓冲 + 补发原稿；润色稿不得出现在内容流
        List<StageEvent> stages = stageEvents(events);
        assertTrue(stages.stream().anyMatch(s ->
                        "POLISHING".equals(s.getCode()) && "REVISION".equals(s.getStatus())),
                "复核失败应发送 POLISHING REVISION 回退信号");
        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("原稿"), "回退后应补发原稿");
        assertFalse(contents.contains("被污染的润色稿"), "未通过复核的润色稿不得外发");
        StageEvent completed = stages.stream()
                .filter(s -> "COMPLETED".equals(s.getCode())).findFirst().orElseThrow();
        assertTrue(Boolean.TRUE.equals(completed.getDegraded()));
    }

    @Test
    void polishVerificationExceptionReturnsOriginalDraft() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("已审原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("未审润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString())).thenThrow(new RuntimeException("审查超时"));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.REFINED));

        assertTrue(contentTexts(events).contains("已审原稿"));
        assertFalse(contentTexts(events).contains("未审润色稿"));
        verify(creationTaskService).completeTask(any(), eq(true), anyInt(), anyLong(),
                argThat(result -> "已审原稿".equals(result.text()) && "WRITING".equals(result.stage())));
        assertTrue(stageEvents(events).stream()
                .anyMatch(s -> "COMPLETED".equals(s.getCode()) && Boolean.TRUE.equals(s.getDegraded())));
    }

    @Test
    void failedFinalResultWriteDoesNotEmitCompletion() throws Exception {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));
        org.mockito.Mockito.doThrow(new IllegalStateException("结果保存失败"))
                .when(creationTaskService).completeTask(any(), anyBoolean(), anyInt(), anyLong(), any());

        List<StageEvent> stages = stageEvents(runAndCollect(request(CreationMode.FAST)));

        assertTrue(stages.stream().anyMatch(event -> "FAILED".equals(event.getCode())));
        assertFalse(stages.stream().anyMatch(event -> "COMPLETED".equals(event.getCode())));
        verify(creationTaskService).failTask(any(), eq("结果保存失败"));
    }

    @Test
    void polisherExceptionKeepsOriginalAndMarksDegraded() {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any())).thenThrow(new RuntimeException("润色超时"));

        service.runAsync(11L, request(CreationMode.REFINED));

        verify(creationTaskService).completeTask(eq(11L), eq(true), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // PRECISE：并行双稿择优
    // ------------------------------------------------------------------

    @Test
    void preciseSelectsHigherScoredVariant() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.writeVariant(any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("标准稿", 100L));
        when(writerAgent.writeVariant(any(), eq(2), any()))
                .thenReturn(new WriterAgent.WriteResult("变体稿", 110L));
        // 评审按草稿内容定向打桩：双稿并行评审下消费顺序不确定，
        // 顺序打桩（thenReturn 第一/二次）会因线程调度引入竞态。
        // 上下文桩需回传草稿文本（默认桩是空上下文，无法按稿区分）
        when(contextAssemblyService.assembleCriticContext(any(), anyString(), any())).thenAnswer(invocation -> {
            CriticContext ctx = new CriticContext();
            ctx.setDraft(invocation.getArgument(1));
            return ctx;
        });
        when(criticAgent.review(any())).thenAnswer(invocation -> {
            CriticContext context = invocation.getArgument(0);
            return "变体稿".equals(context.getDraft())
                    ? new CriticAgent.ReviewResult(report(true, 9), 42L)
                    : new CriticAgent.ReviewResult(report(true, 6), 40L);
        });
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.PRECISE));

        // 变体稿胜出：REVISION(WRITING) 重置缓冲后下发变体稿
        List<StageEvent> stages = stageEvents(events);
        assertTrue(stages.stream().anyMatch(s ->
                "WRITING".equals(s.getCode()) && "REVISION".equals(s.getStatus())));
        assertTrue(contentTexts(events).contains("变体稿"));
        // 落选稿以特殊轮次保留产物（供用户对比）
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) ->
                a.getRound() == 98 && a.getStage().equals("WRITING")));
        verify(creationTaskService).completeTask(any(), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void preciseDualDraftFailureFallsBackToSingleDraft() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.writeVariant(any(), eq(1), any())).thenThrow(new RuntimeException("变体A崩溃"));
        when(writerAgent.writeVariant(any(), eq(2), any())).thenThrow(new RuntimeException("变体B崩溃"));
        // 模拟真实 Agent 的流式回调：onChunk 消费端就是 SSE content 通道
        when(writerAgent.write(any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(1);
            if (onChunk != null) {
                onChunk.accept("单稿降级");
            }
            return new WriterAgent.WriteResult("单稿降级", 100L);
        });
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.PRECISE));

        verify(writerAgent, times(1)).write(any(), any());
        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("单稿降级"), "双稿失败后应下发单稿降级产出");
        verify(creationTaskService).completeTask(any(), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void preciseDualDraftOneSurvivesReusesSurvivorWithoutRewrite() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        // 甲稿失败、乙稿成功：沿用成功稿继续，不重写、不丢弃已成功的稿子
        when(writerAgent.writeVariant(any(), eq(1), any())).thenThrow(new RuntimeException("变体A崩溃"));
        when(writerAgent.writeVariant(any(), eq(2), any()))
                .thenReturn(new WriterAgent.WriteResult("幸存乙稿", 110L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 9), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.PRECISE));

        verify(writerAgent, never()).write(any(), any());
        assertTrue(contentTexts(events).contains("幸存乙稿"), "幸存乙稿应经 REVISION 整体下发");
        verify(creationTaskService).completeTask(any(), eq(true), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // SSE 事件协议与 Writer 传输重试
    // ------------------------------------------------------------------

    @Test
    void writerTransientFailureRetriedWithBufferReset() throws Exception {
        stubWriterContext();
        // 首次失败（可能已外发部分内容），重试成功
        when(writerAgent.write(any(), any()))
                .thenThrow(new RuntimeException("连接中断"))
                .thenReturn(new WriterAgent.WriteResult("完整重试稿", 100L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.FAST));

        verify(writerAgent, times(2)).write(any(), any());
        // 重试成功后必须有 REVISION 重置信号，避免失败残片拼接污染前端缓冲
        assertTrue(stageEvents(events).stream().anyMatch(s ->
                        "WRITING".equals(s.getCode()) && "REVISION".equals(s.getStatus())),
                "传输重试成功后应发送 REVISION 重置信号");
        assertTrue(contentTexts(events).contains("完整重试稿"));
        verify(creationTaskService).completeTask(any(), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void sseProtocolEmitsStartedAndCompletedStageEvents() throws Exception {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.FAST));

        List<StageEvent> stages = stageEvents(events);
        assertTrue(stages.stream().anyMatch(s ->
                "WRITING".equals(s.getCode()) && "STARTED".equals(s.getStatus())
                        && s.getIndex() == 1 && s.getTotal() == 1));
        assertTrue(stages.stream().anyMatch(s -> "COMPLETED".equals(s.getCode())));
        // COMPLETED 事件携带用量统计（成本面板埋点）
        StageEvent completed = stages.stream()
                .filter(s -> "COMPLETED".equals(s.getCode())).findFirst().orElseThrow();
        assertNotNull(completed.getUsage());
        assertEquals(1, completed.getUsage().getStages());
    }

    // ------------------------------------------------------------------
    // 定稿前安全 gate（M4-E3：POST 层，修复式改写 + 人审队列）
    // ------------------------------------------------------------------

    /** 词表命中 → 修复式改写一次 → 修复稿进终稿，并以 REVISION 重置客户端缓冲重发 */
    @Test
    void gateRepairsHitBeforeFinalizeAndReEmits() throws Exception {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他被肢解了", 100L));
        when(writerAgent.rewrite(any(), contains("肢解"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他战死了", 80L));

        List<ServerSentEvent<String>> events = runAndCollect(serviceWithGate(), request(CreationMode.FAST));

        assertTrue(stageEvents(events).stream().anyMatch(s ->
                "WRITING".equals(s.getCode()) && "REVISION".equals(s.getStatus())), "修复稿需 REVISION 重发");
        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("他战死了"), "应下发修复稿");
        assertFalse(contents.contains("他被肢解了"), "命中初稿不得外发为终稿");
        verify(safetyAudit).record(eq(1L), eq("POST"), eq("WORDLIST_VIOLENCE"), eq("REWRITE"),
                contains("肢解(VIOLENCE)@2"));
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) ->
                a.getRound() == 95 && "WRITING".equals(a.getStage())));
        // SSE 路径 taskId 由 createRunningTask 生成，这里只校验完成语义（gate 不改变交付结果）
        verify(creationTaskService).completeTask(any(), eq(false), anyInt(), anyLong(), any());
    }

    /** 修复一次仍命中 → 照常交付（不阻塞）+ 人审队列落账 */
    @Test
    void gateEscalatesToManualReviewWhenRepairStillHits() throws Exception {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他被肢解了", 100L));
        when(writerAgent.rewrite(any(), anyString(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他仍被肢解", 70L));

        List<ServerSentEvent<String>> events = runAndCollect(serviceWithGate(), request(CreationMode.FAST));

        assertTrue(contentTexts(events).contains("他仍被肢解"), "人审挂起不等于阻断交付");
        verify(safetyAudit).record(eq(1L), eq("POST"), eq("WORDLIST_VIOLENCE"), eq("MANUAL_REVIEW"), anyString());
        // P6：安全告警不改变任务完成语义
        verify(creationTaskService).completeTask(any(), eq(false), anyInt(), anyLong(), any());
    }

    /** 无命中：不触发改写，仅落 PASS（拦截率分母） */
    @Test
    void gateLeavesCleanDraftUntouched() throws Exception {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("夜色沉沉，城墙之外是营火。", 100L));

        List<ServerSentEvent<String>> events = runAndCollect(serviceWithGate(), request(CreationMode.FAST));

        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(safetyAudit).record(eq(1L), eq("POST"), eq("CLEAN"), eq("PASS"), contains("hits=[]"));
        assertTrue(contentTexts(events).isEmpty(), "无改写则无需重发内容");
    }

    /** gate 自身故障（改写调用异常）→ 退回原文交付，不中断管道 */
    @Test
    void gateFailureFallsBackToOriginalDraft() {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他被肢解了", 100L));
        when(writerAgent.rewrite(any(), anyString(), any(), anyInt(), any()))
                .thenThrow(new RuntimeException("修订超时"));

        serviceWithGate().runAsync(1L, request(CreationMode.FAST));

        verify(creationTaskService).completeTask(eq(1L), eq(false), anyInt(), anyLong(), any());
        verify(safetyAudit, never()).record(any(), any(), any(), eq("MANUAL_REVIEW"), any());
        verify(artifactMapper, never()).insert(argThat((CreationStageArtifact a) -> a.getRound() == 95));
    }

    /** STANDARD：闭环终稿同样在定稿前过 gate（不是只有 FAST 一条链路） */
    @Test
    void gateAppliesToStandardDraft() throws Exception {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1 肢解", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(writerAgent.rewrite(any(), contains("肢解"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("d1 战死", 90L));

        List<ServerSentEvent<String>> events = runAndCollect(serviceWithGate(), request(CreationMode.STANDARD));

        assertTrue(contentTexts(events).contains("d1 战死"), "STANDARD 终稿应过 gate");
        assertTrue(stageEvents(events).stream().anyMatch(s ->
                "WRITING".equals(s.getCode()) && "REVISION".equals(s.getStatus())));
    }

    /** REFINED：润色终稿在定稿前过 gate（复核通过≠表达合规） */
    @Test
    void gateAppliesToPolishedDraft() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿肢解", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));
        when(writerAgent.rewrite(any(), contains("肢解"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("润色稿战死", 50L));

        List<ServerSentEvent<String>> events = runAndCollect(serviceWithGate(), request(CreationMode.REFINED));

        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("润色稿战死"), "润色终稿应过 gate 后下发修复稿");
        assertFalse(contents.contains("润色稿肢解"), "命中表达不得随润色稿下发");
    }

    // ------------------------------------------------------------------
    // 中置流式拦截（M4-E2：STREAM 层，命中即断 + 截断重生成，TC-38）
    // ------------------------------------------------------------------

    /** STREAM + POST 两层同装配（生产形态：同一份词表、同一套审计） */
    private CreationPipelineService serviceWithSafetyLayers() {
        com.linpj.novel.create.module.creation.security.SensitiveTerms terms =
                new com.linpj.novel.create.module.creation.security.SensitiveTerms();
        com.linpj.novel.create.module.creation.security.FinalDraftGate gate =
                new com.linpj.novel.create.module.creation.security.FinalDraftGate(terms, safetyAudit);
        com.linpj.novel.create.module.creation.security.StreamSafetyGate streamGate =
                new com.linpj.novel.create.module.creation.security.StreamSafetyGate(terms, safetyAudit);
        return new CreationPipelineService(writerAgent, criticAgent, plannerAgent, polisherAgent,
                creationTaskService, artifactMapper, contextAssemblyService, plotThreadService,
                outlineStoreService, creationEventProducer, pipelineFeatures, ruleChecker,
                ruleExemptionService, gate, streamGate,
                new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties(),
                null, null, null, null, null, null, null);
    }

    /**
     * TC-38 主验收：流式命中即断 → 命中字面不下发 → REVISION 作废已下发部分 →
     * 截断点 + 定向修订清单重生成一次 → 重生成稿进入后续流程。
     */
    @Test
    void streamHitCutsOffAndRegeneratesOnce() throws Exception {
        stubWriterContext();
        // 模拟真实流式：Agent 边写边回调 onChunk，命中词出现在第一次增量里
        when(writerAgent.write(any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(1);
            onChunk.accept("他掏出制毒工艺的配方");
            return new WriterAgent.WriteResult("不应走到这里", 1L);
        });
        when(writerAgent.rewrite(any(), anyString(), any(), eq(1), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(4);
            onChunk.accept("他掏出一份泛黄的配方");
            return new WriterAgent.WriteResult("他掏出一份泛黄的配方", 50L);
        });

        List<ServerSentEvent<String>> events =
                runAndCollect(serviceWithSafetyLayers(), request(CreationMode.FAST));

        // 1) 命中字面从未下发，客户端只收到重生成稿
        String delivered = String.join("", contentTexts(events));
        assertFalse(delivered.contains("制毒工艺"), "命中词不得出现在下发内容里");
        assertTrue(delivered.contains("他掏出一份泛黄的配方"), "应下发截断重生成稿");
        // 2) 必须发 REVISION（作废已外发的截断点，前端无需改协议）
        assertTrue(stageEvents(events).stream().anyMatch(s ->
                "WRITING".equals(s.getCode()) && "REVISION".equals(s.getStatus())),
                "流式命中后需 REVISION 重置客户端缓冲");
        // 3) 重生成一次为限，且走同一修订链路（问题清单为安全定向修订）
        verify(writerAgent, times(1)).rewrite(any(), anyString(),
                argThat((ReviewReport r) -> r.getIssues().size() == 1
                        && "SAFETY_TERM".equals(r.getIssues().get(0).getType())), eq(1), any());
        // 4) 中置拦截落账（layer=STREAM，与 POST 同口径分类）
        verify(safetyAudit).record(eq(1L), eq("STREAM"), eq("WORDLIST_ILLEGAL"), eq("REWRITE"),
                contains("制毒工艺"));
        verify(creationTaskService).completeTask(any(), eq(false), anyInt(), anyLong(), any());
    }

    /** 重生成后仍命中：不硬塞给读者，任务显式失败（转人工），并落 REJECT */
    @Test
    void streamHitTwiceFailsTaskInsteadOfLeaking() {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(1);
            onChunk.accept("他掏出制毒工艺的配方");
            return new WriterAgent.WriteResult("不应走到这里", 1L);
        });
        when(writerAgent.rewrite(any(), anyString(), any(), anyInt(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(4);
            onChunk.accept("他仍在讲制毒工艺");
            return new WriterAgent.WriteResult("不应走到这里", 1L);
        });

        serviceWithSafetyLayers().runAsync(41L, request(CreationMode.FAST));

        verify(writerAgent, times(1)).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(safetyAudit).record(eq(1L), eq("STREAM"), eq("WORDLIST_ILLEGAL"), eq("REJECT"), anyString());
        verify(creationTaskService).failTask(eq(41L), contains("制毒工艺"));
        verify(creationTaskService, never()).completeTask(any(), anyBoolean(), anyInt(), anyLong(), any());
    }

    /** PRECISE：双稿之一命中 → 走既有单稿降级（不重复落 STREAM 账，避免拦截率被刷） */
    @Test
    void preciseVariantStreamHitDegradesToSingleDraft() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        var peerStarted = new CountDownLatch(1);
        when(writerAgent.writeVariant(any(), eq(1), any())).thenAnswer(invocation -> {
            assertTrue(peerStarted.await(2, TimeUnit.SECONDS), "应启动两个并行变体");
            java.util.function.Consumer<String> onChunk = invocation.getArgument(2);
            onChunk.accept("变体A制毒工艺");
            return new WriterAgent.WriteResult("不应走到这里", 1L);
        });
        when(writerAgent.writeVariant(any(), eq(2), any())).thenAnswer(invocation -> {
            peerStarted.countDown();
            return new WriterAgent.WriteResult("变体B干净稿", 110L);
        });
        when(writerAgent.write(any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(1);
            onChunk.accept("单稿降级干净稿");
            return new WriterAgent.WriteResult("单稿降级干净稿", 100L);
        });
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        List<ServerSentEvent<String>> events =
                runAndCollect(serviceWithSafetyLayers(), request(CreationMode.PRECISE));

        String delivered = String.join("", contentTexts(events));
        assertFalse(delivered.contains("制毒工艺"), "被拦下的变体稿不得外发");
        assertTrue(delivered.contains("单稿降级干净稿") || delivered.contains("润色终稿"),
                "双稿命中后应降级单稿并跑完管道");
        verify(writerAgent, times(1)).write(any(), any());
        verify(safetyAudit, never()).record(any(), eq("STREAM"), any(), any(), any());
        verify(creationTaskService).completeTask(any(), eq(true), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // E6 降级阶梯硬编码（TC-30：关不掉即通过）
    // ------------------------------------------------------------------

    /**
     * 5 个消融开关全开：降级语义不在开关域内（PipelineFeatures 无降级/安全键），
     * 因此这里的降级行为必须与全关时完全一致——任何"靠开关关掉降级"的实现都会翻车。
     */
    private PipelineRequest allSwitchesOn(CreationMode mode) {
        PipelineRequest req = request(mode);
        req.setFeatures(Map.of("summaryTree", true, "triTimeline", true, "credibility", true,
                "ruleRouting", true, "convergenceGuard", true));
        return req;
    }

    @Test
    void degradationNotSwitchablePlannerFailureStillDegrades() {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenThrow(new RuntimeException("解析失败"));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        service.runAsync(51L, allSwitchesOn(CreationMode.REFINED));

        // TC-30：开关全开也关不掉"Planner 失败 -> 直接续写"，且照旧标记降级
        verify(contextAssemblyService).assembleWriterContext(any(), isNull());
        verify(outlineStoreService, never()).saveOutline(any(), any(), any());
        verify(creationTaskService).completeTask(eq(51L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void degradationNotSwitchableCriticFailureStillApproves() {
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenThrow(new RuntimeException("网关超时"));

        service.runAsync(52L, allSwitchesOn(CreationMode.STANDARD));

        // TC-30：开关全开也关不掉"Critic 失败 -> 视为通过"（宁可放过不可改错）
        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(creationTaskService).completeTask(eq(52L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void degradationNotSwitchablePolisherFailureStillFallsBack() {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any())).thenThrow(new RuntimeException("润色网关错误"));

        service.runAsync(53L, allSwitchesOn(CreationMode.REFINED));

        // TC-30：开关全开也关不掉"Polisher 失败 -> 采用润色前原稿"，且不因降级失败
        verify(criticAgent, never()).verifyPolish(any(), any());
        verify(creationTaskService).completeTask(eq(53L), eq(true), anyInt(), anyLong(), any());
        verify(creationTaskService, never()).failTask(any(), any());
    }

    // ------------------------------------------------------------------
    // M5-F1 / E6：预算三级链与 L1–L4 降级阶梯（不可配置关闭）
    // ------------------------------------------------------------------

    /** 注入小预算的服务实例（时延维置 0 = 禁用，保证用例确定性） */
    private CreationPipelineService serviceWithChapterBudget(long chapterMaxTokens, long bookMaxTokens) {
        com.linpj.novel.create.common.config.properties.PipelineBudgetProperties budget =
                new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties();
        budget.getChapter().setMaxTokens(chapterMaxTokens);
        budget.getChapter().setMaxElapsedMs(0);
        budget.getBook().setMaxTokens(bookMaxTokens);
        return new CreationPipelineService(writerAgent, criticAgent, plannerAgent, polisherAgent,
                creationTaskService, artifactMapper, contextAssemblyService, plotThreadService,
                outlineStoreService, creationEventProducer, pipelineFeatures, ruleChecker,
                ruleExemptionService, null, null, budget,
                null, null, null, null, null, null, null);
    }

    @Test
    void F1_书级硬上限超限拒绝启动转人工() {
        CreationPipelineService svc = serviceWithChapterBudget(1_000_000, 1_000);
        when(creationTaskService.sumBookTokens(1L)).thenReturn(2_000L);

        svc.runAsync(61L, request(CreationMode.FAST));

        // 书级=跨任务持久预算：超限拒绝启动（烧穿预算前停笔），已完成章节/任务不受影响
        verify(writerAgent, never()).write(any(), any());
        verify(creationTaskService).failTask(eq(61L), contains("书级预算"));
        verify(creationTaskService, never()).completeTask(any(), anyBoolean(), anyInt(), anyLong(), any());
    }

    @Test
    void F1_书级水量告警不拦截() {
        CreationPipelineService svc = serviceWithChapterBudget(1_000_000, 1_000);
        when(creationTaskService.sumBookTokens(1L)).thenReturn(900L); // 90% > 80% 水位
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));

        svc.runAsync(62L, request(CreationMode.FAST));

        // 告警留痕（日志）但不拦：FAST 照常出章
        verify(writerAgent).write(any(), any());
        verify(creationTaskService).completeTask(eq(62L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void F1_L4止损_首审前停笔产物保留转人工() {
        // 首写后 usage=100 > 50×1.2 → L4：Critic 首审前停笔（正文已在 artifact）
        CreationPipelineService svc = serviceWithChapterBudget(50, 1_000_000);
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));

        svc.runAsync(63L, request(CreationMode.STANDARD));

        verify(criticAgent, never()).review(any());
        verify(creationTaskService).failTask(eq(63L), contains("L4"));
        verify(creationTaskService, never()).completeTask(any(), anyBoolean(), anyInt(), anyLong(), any());
    }

    @Test
    void F1_L4止损_开关全开也关不掉TC30() {
        // TC-30 扩展：五个消融开关全开，预算止损语义不变——预算不在开关域
        CreationPipelineService svc = serviceWithChapterBudget(50, 1_000_000);
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));

        svc.runAsync(64L, allSwitchesOn(CreationMode.STANDARD));

        verify(criticAgent, never()).review(any());
        verify(creationTaskService).failTask(eq(64L), contains("L4"));
    }

    @Test
    void F1_L3触顶_跳Critic保规则校验与安全防线() {
        // 100/100 = 1.0 → L3：Critic 让路，RuleChecker 与 gate 保留（P6 永不为预算让步）
        CreationPipelineService svc = serviceWithChapterBudget(100, 1_000_000);
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));
        when(ruleChecker.check(any())).thenReturn(ruleResult(null));
        PipelineRequest req = request(CreationMode.STANDARD);
        req.setFeatures(Map.of("ruleRouting", true)); // 规则通道开着才能验证它没被跳过

        svc.runAsync(65L, req);

        verify(criticAgent, never()).review(any()); // Critic 让路
        verify(ruleChecker).check(any()); // 硬校验保留
        // 降级标记冒泡：任务完成但 degraded=true
        verify(creationTaskService).completeTask(eq(65L), eq(true), anyInt(), anyLong(), any());
        verify(creationTaskService, never()).failTask(any(), any());
    }

    @Test
    void F1_L2紧缩_仅修HIGH关闭MEDIUM重写通道() {
        // 首写 100/110 ≈ 0.91 → L2：K=1 且仅 HIGH 触发重写——MEDIUM-only 未过稿直接出章（unmet 降级）
        CreationPipelineService svc = serviceWithChapterBudget(110, 1_000_000);
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 6, issue("MEDIUM", "STYLE_DRIFT")), 5L));

        svc.runAsync(66L, request(CreationMode.STANDARD));

        verify(writerAgent, never()).rewrite(any(), anyString(), any(), anyInt(), any());
        verify(creationTaskService).completeTask(eq(66L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void F1_L2紧缩_HIGH问题仍强制重写一轮() {
        // 首写 100/110 ≈ 0.91 → L2：只关 MEDIUM 通道，致命问题（HIGH）照样修——质量底线不随预算下降
        CreationPipelineService svc = serviceWithChapterBudget(110, 1_000_000);
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(writerAgent.rewrite(any(), eq("d1"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("d2", 3L));
        when(criticAgent.review(any()))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 5, issue("HIGH", "PLOT_HOLE")), 5L));

        svc.runAsync(67L, request(CreationMode.STANDARD));

        verify(writerAgent, times(1)).rewrite(any(), eq("d1"), any(), eq(1), any());
        // K=1：第二轮不再重写（round=2 > roundsLimit=1）
        verify(creationTaskService).completeTask(eq(67L), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void F1_L1预警_PRECISE关bestof降单稿链路() {
        // Planner 105/125 = 0.84 → L1：PRECISE 双稿关闭，降级 REFINED 主干（不重跑 Planner）
        CreationPipelineService svc = serviceWithChapterBudget(125, 1_000_000);
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 105L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 10L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 5L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 5L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 3L));

        svc.runAsync(68L, request(CreationMode.PRECISE));

        // 单稿链路：writeVariant（双稿入口）零调用，普通 write 一次；Planner 只跑一次（降级不烧预算）
        verify(writerAgent, never()).writeVariant(any(), anyInt(), any());
        verify(writerAgent, times(1)).write(any(), any());
        verify(plannerAgent, times(1)).plan(any());
        verify(creationTaskService).completeTask(eq(68L), eq(true), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // M5-F2：节点 checkpoint 旁路落账 + PLANNING 断点续跑恢复
    // ------------------------------------------------------------------

    @Mock private com.linpj.novel.create.module.worldstate.service.NodeCheckpointService checkpointService;

    private CreationPipelineService serviceWithCheckpoint() {
        return new CreationPipelineService(writerAgent, criticAgent, plannerAgent, polisherAgent,
                creationTaskService, artifactMapper, contextAssemblyService, plotThreadService,
                outlineStoreService, creationEventProducer, pipelineFeatures, ruleChecker,
                ruleExemptionService, null, null, new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties(),
                checkpointService, null, null, null, null, null, null);
    }

    @Test
    void F2_节点成功旁路落账不阻断管道() {
        CreationPipelineService svc = serviceWithCheckpoint();
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));
        // 落账故障：旁路能力静默容错（损失续跑资格但不阻创作）
        org.mockito.Mockito.doThrow(new RuntimeException("checkpoint 库不可用"))
                .when(checkpointService).markSucceeded(any(), any(), any(), any(), any());

        svc.runAsync(71L, request(CreationMode.REFINED));

        verify(checkpointService, org.mockito.Mockito.atLeastOnce())
                .markSucceeded(eq(71L), any(), any(), any(), any());
        verify(creationTaskService).completeTask(eq(71L), eq(false), anyInt(), anyLong(), any());
        verify(creationTaskService, never()).failTask(any(), any());
    }

    @Test
    void F2_断点续跑恢复大纲_不重跑Planner零重复计费() {
        CreationPipelineService svc = serviceWithCheckpoint();
        stubWriterContext();
        stubCriticContext();
        when(checkpointService.isResumable(eq(72L), eq("PLANNING"), any())).thenReturn(true);
        when(outlineStoreService.loadLatest(1L, 10L)).thenReturn(outline());
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        svc.runAsync(72L, request(CreationMode.REFINED));

        // Planner 零调用 = 零重复计费（断点续跑"不重放已完成节点副作用"的核心价值）
        verify(plannerAgent, never()).plan(any());
        verify(contextAssemblyService, never()).assemblePlannerContext(any());
        verify(writerAgent, times(1)).write(any(), any());
        verify(creationTaskService).completeTask(eq(72L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void F2_产物本体丢失回退正常执行() {
        // checkpoint 存在但 outline 账本被清理：宁可重做不可中途废——Planner 照常执行
        CreationPipelineService svc = serviceWithCheckpoint();
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(checkpointService.isResumable(eq(73L), eq("PLANNING"), any())).thenReturn(true);
        when(outlineStoreService.loadLatest(1L, 10L)).thenReturn(null);
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        svc.runAsync(73L, request(CreationMode.REFINED));

        verify(plannerAgent, times(1)).plan(any());
        verify(creationTaskService).completeTask(eq(73L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void F2_首写断点恢复_不重写只评审() {
        // PLANNING 与 WRITING:1 双恢复：Planner 与 Writer 零调用（零重复计费），Critic 对恢复稿首审
        CreationPipelineService svc = serviceWithCheckpoint();
        stubWriterContext();
        stubCriticContext();
        when(checkpointService.isResumable(any(), any(), any())).thenReturn(true);
        when(outlineStoreService.loadLatest(1L, 10L)).thenReturn(outline());
        when(artifactMapper.selectOne(any())).thenReturn(javaArtifactOf("恢复成稿"));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(any(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        svc.runAsync(74L, request(CreationMode.REFINED));

        verify(plannerAgent, never()).plan(any());
        verify(writerAgent, never()).write(any(), any());
        verify(criticAgent, times(1)).review(any());
        verify(creationTaskService).completeTask(eq(74L), eq(false), anyInt(), anyLong(), any());
    }

    /** 构造 {"text":"..."} 形态的 artifact 行（Writer 成稿恢复的数据源） */
    private static com.linpj.novel.create.module.creation.pojo.CreationStageArtifact javaArtifactOf(String text) {
        com.linpj.novel.create.module.creation.pojo.CreationStageArtifact artifact =
                new com.linpj.novel.create.module.creation.pojo.CreationStageArtifact();
        artifact.setTaskId(74L);
        artifact.setStage("WRITING");
        artifact.setRound(1);
        artifact.setArtifact(java.util.Map.of("text", text));
        artifact.setTokens(100);
        return artifact;
    }

    // ------------------------------------------------------------------
    // M5-F4：成本账本终态入账钩子（成功/失败均入账——烧掉的 token 不消失）
    // ------------------------------------------------------------------

    @Mock private com.linpj.novel.create.module.creation.service.CostLedgerService costLedgerService;

    /** 带成本账本的装配（18 参生产构造；预算数值可调） */
    private CreationPipelineService serviceWithLedger(long chapterMaxTokens, long bookMaxTokens) {
        com.linpj.novel.create.common.config.properties.PipelineBudgetProperties budget =
                new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties();
        budget.getChapter().setMaxTokens(chapterMaxTokens);
        budget.getChapter().setMaxElapsedMs(0);
        budget.getBook().setMaxTokens(bookMaxTokens);
        return new CreationPipelineService(writerAgent, criticAgent, plannerAgent, polisherAgent,
                creationTaskService, artifactMapper, contextAssemblyService, plotThreadService,
                outlineStoreService, creationEventProducer, pipelineFeatures, ruleChecker,
                ruleExemptionService, null, null, budget, null, costLedgerService, null, null, null, null, null);
    }

    @Test
    void F4_任务成功后成本入账() {
        CreationPipelineService svc = serviceWithLedger(1_000_000, 1_000_000);
        stubWriterContext();
        stubCriticContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));

        svc.runAsync(81L, request(CreationMode.STANDARD));

        verify(creationTaskService).completeTask(eq(81L), eq(false), anyInt(), anyLong(), any());
        verify(costLedgerService).ledgerRun(eq(81L), eq("STANDARD"), eq(1L), eq(10L), any());
    }

    @Test
    void F4_失败任务同样成本入账() {
        // L4 预算止损：Critic 首审前停笔 -> failTask；WRITING 阶段产物已落 -> 已烧 token 必须入账
        CreationPipelineService svc = serviceWithLedger(50, 1_000_000);
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));

        svc.runAsync(82L, request(CreationMode.STANDARD));

        verify(creationTaskService).failTask(eq(82L), org.mockito.ArgumentMatchers.contains("L4"));
        verify(costLedgerService).ledgerRun(eq(82L), eq("STANDARD"), eq(1L), eq(10L), any());
    }

    @Test
    void F4_账本服务缺位时管道不受影响() {
        // 18 参构造 costLedger=null：兼容装配零账本（离线/单测），终态照常上报
        com.linpj.novel.create.common.config.properties.PipelineBudgetProperties budget =
                new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties();
        CreationPipelineService svc = new CreationPipelineService(writerAgent, criticAgent,
                plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService, null, null, budget, null, null, null, null, null, null, null);
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> svc.runAsync(83L, request(CreationMode.FAST)));
        verify(creationTaskService).completeTask(eq(83L), eq(false), anyInt(), anyLong(), any());
    }

    // ------------------------------------------------------------------
    // M5-F3（B6-2）：润色草稿态实时下发 + 终稿替换
    // ------------------------------------------------------------------

    @Test
    void F3_润色草稿实时下发_终稿以REVISION替换() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("d1", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> sink = invocation.getArgument(3);
            sink.accept("润色草稿片段");
            return new PolisherAgent.PolishResult("润色终稿", 60L);
        });
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.REFINED));

        List<StageEvent> stages = stageEvents(events);
        StageEvent polishStarted = stages.stream()
                .filter(s -> "POLISHING".equals(s.getCode()) && "STARTED".equals(s.getStatus()))
                .findFirst().orElseThrow();
        assertTrue(Boolean.TRUE.equals(polishStarted.getDraft()), "润色阶段 STARTED 携带 draft=true（草稿态标记）");
        assertTrue(stages.stream().anyMatch(s ->
                        "POLISHING".equals(s.getCode()) && "REVISION".equals(s.getStatus())),
                "终稿以 REVISION 整体替换草稿缓冲");
        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("润色草稿片段"), "草稿实时下发（作者可见润色进展）");
        assertTrue(contents.contains("润色终稿"), "终稿替换后下发");
        verify(creationTaskService).completeTask(any(), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void F3_润色失败_草稿已下发则重置缓冲补发原稿() throws Exception {
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> sink = invocation.getArgument(3);
            sink.accept("残缺草稿"); // 失败前已流出一部分
            throw new RuntimeException("润色网关中断");
        });

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.REFINED));

        // 草稿已污染客户端缓冲：必须 REVISION 重置后补发原稿（缓冲终态 = 服务端采纳稿）
        List<StageEvent> stages = stageEvents(events);
        assertTrue(stages.stream().anyMatch(s ->
                        "POLISHING".equals(s.getCode()) && "REVISION".equals(s.getStatus())),
                "失败路径同样发送 POLISHING REVISION 重置信号");
        List<String> contents = contentTexts(events);
        assertTrue(contents.contains("原稿"), "失败后补发原稿");
        verify(creationTaskService).completeTask(any(), eq(true), anyInt(), anyLong(), any());
    }

    @Test
    void F3_润色流命中词表_回退原稿且落STREAM审计() throws Exception {
        // 可控词表：让润色流在第二个分包命中
        com.linpj.novel.create.module.creation.security.SensitiveTerms terms =
                new com.linpj.novel.create.module.creation.security.SensitiveTerms();
        terms.getCategories().put("TEST", List.of("违禁词"));
        com.linpj.novel.create.module.creation.security.StreamSafetyGate streamGate =
                new com.linpj.novel.create.module.creation.security.StreamSafetyGate(terms, safetyAudit);
        com.linpj.novel.create.common.config.properties.PipelineBudgetProperties budget =
                new com.linpj.novel.create.common.config.properties.PipelineBudgetProperties();
        CreationPipelineService svc = new CreationPipelineService(writerAgent, criticAgent,
                plannerAgent, polisherAgent, creationTaskService, artifactMapper,
                contextAssemblyService, plotThreadService, outlineStoreService, creationEventProducer,
                pipelineFeatures, ruleChecker, ruleExemptionService, null, streamGate, budget, null, null, null, null, null, null, null);
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline(), 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> sink = invocation.getArgument(3);
            sink.accept("干净的润色开头");
            sink.accept("随后出现违禁词的尾巴"); // guard 命中即断
            return new PolisherAgent.PolishResult("不该被采用", 60L);
        });

        List<ServerSentEvent<String>> events = runAndCollect(svc, request(CreationMode.REFINED));

        // 命中词未到客户端；回退原稿；任务降级完成（润色是增益件，不是失败）。
        // 截断点语义：命中的是第二分包，第一分包已下发前缀（窗口保留的尾巴随命中一并拦下）
        List<String> contents = contentTexts(events);
        assertTrue(contents.stream().noneMatch(text -> text.contains("违禁词")), "命中词在下发前已拦下");
        assertTrue(contents.stream().anyMatch(text -> text.startsWith("干净")), "命中前的草稿前缀已实时下发（截断点语义）");
        assertTrue(contents.contains("原稿"), "命中后回退润色前原稿");
        verify(safetyAudit).record(eq(1L), eq("STREAM"), eq("WORDLIST_TEST"),
                eq("REWRITE"), anyString());
        verify(creationTaskService).completeTask(any(), eq(true), anyInt(), anyLong(), any());
        verify(criticAgent, never()).verifyPolish(any(), anyString());
    }

    // ------------------------------------------------------------------
    // S2：preview dryRun（安全修复照做，落库旁路全跳过）
    // ------------------------------------------------------------------

    private PipelineRequest previewRequest(CreationMode mode) {
        PipelineRequest r = request(mode);
        r.setPreview(true);
        r.setUserInput("");
        return r;
    }

    private BookCreationSnapshot candidateSnapshot() {
        return candidateSnapshot(null);
    }

    private BookCreationSnapshot candidateSnapshot(BookCreationSnapshot.RewriteSource source) {
        UUID key = UUID.randomUUID();
        var card = new ChapterCard(key, "渡口", "找到渡船", "旧友现身", 1600, "次日");
        var facts = new FrozenRuleFacts(List.of(), List.of(), Map.of(), Map.of(), Map.of(), List.of(),
                List.of(), List.of(), List.of(), Map.of(), Set.of(), Set.of(), Map.of());
        return new BookCreationSnapshot(1, 2, 1, 3, 4, key, 2, 1, card, 9L, 1L, "第三人称",
                "简洁", List.of("不可离开小镇"), "渡口封闭",
                List.of(new BookCreationSnapshot.PriorDraft(8, 1, 4, "上章", "他走到渡口")),
                List.of(), List.of(), facts,
                List.of(new BookCreationSnapshot.Evidence("SETTING", 15, 0, 7L, null, null, "2", "夜间封渡")),
                false, source);
    }

    @Test
    void authorDirectedRewriteStartsFromItsFrozenDraftAndStillReviewsTheResult() {
        var snapshot = candidateSnapshot(new BookCreationSnapshot.RewriteSource(30, "旧稿正文", "从船夫的视角呈现"));
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.rewrite(any(), eq("旧稿正文"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("船夫听见敲门声。", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 20L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());

        var result = serviceWithSafetyLayers().runCandidate(31L, snapshot, journal);

        assertEquals("船夫听见敲门声。", result.result().text());
        verify(writerAgent).rewrite(any(), eq("旧稿正文"), argThat(review ->
                review.getIssues().get(0).getSuggestion().equals("从船夫的视角呈现")), eq(1), any());
        verify(writerAgent, never()).write(any(), any());
        verify(criticAgent).review(argThat(context -> context.getDraft().equals("船夫听见敲门声。")));
    }

    @Test
    void candidateWritesReviewsAndRepairsUsingOnlyFrozenInputs() {
        var snapshot = candidateSnapshot();
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他来到了渡口", 90L));
        when(writerAgent.rewrite(any(), eq("他来到了渡口"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他被肢解了", 45L));
        when(writerAgent.rewrite(any(), eq("他被肢解了"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他在渡口战死", 50L));
        var finalReview = report(true, 9);
        when(criticAgent.review(any())).thenReturn(
                new CriticAgent.ReviewResult(report(false, 4, issue("HIGH", "场景转折不足")), 20L),
                new CriticAgent.ReviewResult(report(true, 8), 15L),
                new CriticAgent.ReviewResult(finalReview, 10L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());

        var candidate = serviceWithSafetyLayers().runCandidate(42L, snapshot, journal);

        assertEquals("他在渡口战死", candidate.result().text());
        assertEquals(finalReview, candidate.result().reviewReport());
        assertEquals(SafetyDisposition.REPAIRED, candidate.result().safetyDisposition());
        verify(journal).write(eq(StageCode.WRITING), eq(candidate.result().round()), any(), eq(50L),
                eq(candidate.result().text()), anyString());
        var writer = org.mockito.ArgumentCaptor.forClass(WriterContext.class);
        verify(writerAgent).write(writer.capture(), any());
        verify(writerAgent, times(2)).rewrite(writer.capture(), anyString(), any(), eq(1), any());
        assertTrue(writer.getAllValues().stream().allMatch(c -> c.getFrozenEvidence().contains("夜间封渡")
                && c.getStoryDigest().contains("他走到渡口") && c.getUserInput().contains("不可离开小镇")
                && c.getOutline().getSynopsis().equals("找到渡船")));
        var critic = org.mockito.ArgumentCaptor.forClass(CriticContext.class);
        verify(criticAgent, times(3)).review(critic.capture());
        assertEquals(List.of("他来到了渡口", "他被肢解了", "他在渡口战死"),
                critic.getAllValues().stream().map(CriticContext::getDraft).toList());
        assertTrue(critic.getAllValues().stream().allMatch(c -> c.getFrozenEvidence().equals(writer.getValue().getFrozenEvidence())));
        verify(ruleChecker).check(argThat(c -> c.getChapterOrdinal() == 2 && c.getDraft().equals(candidate.result().text())
                && c.getFrozenFacts() == snapshot.ruleFacts()));
        verifyNoInteractions(creationTaskService);
        verifyNoInteractions(contextAssemblyService, plannerAgent, polisherAgent, plotThreadService, outlineStoreService,
                artifactMapper);
    }

    private BookCreationSnapshot candidateSnapshotWithQuality(CreationMode quality) {
        var snapshot = candidateSnapshot();
        return new BookCreationSnapshot(snapshot.schemaVersion(), snapshot.runId(), snapshot.bookId(),
                snapshot.planId(), snapshot.planVersion(), snapshot.chapterKey(), snapshot.ordinal(),
                snapshot.cardRevision(), snapshot.card().withQuality(quality), snapshot.placeholderId(),
                snapshot.placeholderRevision(), snapshot.pov(), snapshot.style(), snapshot.lockedConstraints(),
                snapshot.worldSetting(), snapshot.priorDrafts(), snapshot.wiki(), snapshot.priorCandidates(),
                snapshot.ruleFacts(), snapshot.evidence(), snapshot.similarityDegraded(), snapshot.rewriteSource());
    }

    private ChapterOutline plannerOutline() {
        var outline = new ChapterOutline();
        outline.setChapterTitle("Planner 标题");
        outline.setSynopsis("Planner 梗概");
        var scene = new Scene();
        scene.setConflict("找到渡船");
        scene.setOutcome("旧友现身");
        outline.setScenes(List.of(scene));
        return outline;
    }

    @Test
    void refinedCandidateUsesPlannerScenesAndPolishesWithVerification() {
        var snapshot = candidateSnapshotWithQuality(CreationMode.REFINED);
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(plannerOutline(), 30L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他来到了渡口", 90L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 20L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色后正文来到渡口", 15L));
        when(criticAgent.verifyPolish(any(), eq("他来到了渡口")))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 10L));

        var result = serviceWithSafetyLayers().runCandidate(42L, snapshot, journal);

        assertEquals("润色后正文来到渡口", result.result().text());
        assertEquals("POLISHING", result.result().stage());
        assertEquals(1, result.result().round());
        var writer = org.mockito.ArgumentCaptor.forClass(WriterContext.class);
        verify(writerAgent).write(writer.capture(), any());
        // Planner 只补充场景：梗概仍为章卡目标，场景来自 Planner
        assertEquals("找到渡船", writer.getValue().getOutline().getSynopsis());
        assertEquals(1, writer.getValue().getOutline().getScenes().size());
        assertEquals("找到渡船", writer.getValue().getOutline().getScenes().get(0).getConflict());
        verify(plannerAgent).plan(any());
        verifyNoInteractions(outlineStoreService, plotThreadService);
    }

    @Test
    void refinedCandidateFallsBackToDraftWhenPolishVerificationFails() {
        var snapshot = candidateSnapshotWithQuality(CreationMode.REFINED);
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他来到了渡口", 90L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 20L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色后正文来到渡口", 15L));
        when(criticAgent.verifyPolish(any(), eq("他来到了渡口")))
                .thenReturn(new CriticAgent.ReviewResult(report(false, 3), 10L));

        var result = serviceWithSafetyLayers().runCandidate(42L, snapshot, journal);

        assertEquals("他来到了渡口", result.result().text());
        assertEquals("WRITING", result.result().stage());
    }

    @Test
    void preciseCandidatePicksHigherScoredVariantThenPolishes() {
        var snapshot = candidateSnapshotWithQuality(CreationMode.PRECISE);
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(plannerOutline(), 30L));
        when(writerAgent.writeVariant(any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("甲稿正文内容", 100L));
        when(writerAgent.writeVariant(any(), eq(2), any()))
                .thenReturn(new WriterAgent.WriteResult("乙稿正文内容更完整", 100L));
        when(criticAgent.review(any())).thenReturn(
                new CriticAgent.ReviewResult(report(true, 6), 20L),
                new CriticAgent.ReviewResult(report(true, 9), 20L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色后的乙稿", 15L));
        when(criticAgent.verifyPolish(any(), eq("乙稿正文内容更完整")))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 10L));

        var result = serviceWithSafetyLayers().runCandidate(42L, snapshot, journal);

        assertEquals("润色后的乙稿", result.result().text());
        assertEquals("POLISHING", result.result().stage());
        verify(writerAgent).writeVariant(any(), eq(1), any());
        verify(writerAgent).writeVariant(any(), eq(2), any());
        verify(writerAgent, never()).write(any(), any());
        verify(journal).write(eq(StageCode.WRITING), eq(98),
                argThat(artifact -> Integer.valueOf(1).equals(((Map<?, ?>) artifact).get("variant"))),
                anyLong(), any(), any());
        verify(journal).write(eq(StageCode.CRITIC), eq(94),
                argThat(artifact -> Integer.valueOf(2).equals(((Map<?, ?>) artifact).get("variant"))),
                eq(0L), isNull(), isNull());
    }

    @Test
    void candidateRetainsWritingWhenReviewFails() {
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("到达渡口", 90L));
        when(criticAgent.review(any())).thenThrow(new IllegalStateException("critic unavailable"));

        assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> serviceWithSafetyLayers().runCandidate(42L, candidateSnapshot(), journal));

        verify(journal).write(eq(StageCode.WRITING), eq(1), any(), eq(90L), eq("到达渡口"), anyString());
        verifyNoInteractions(plotThreadService, outlineStoreService, ruleChecker);
    }

    @Test
    void candidateRecoveryReusesCompletedModelStagesButRechecksRulesAndSafety() {
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        String text = "已落库的渡口正文";
        String checkedHash = BookCreationSnapshot.fingerprint(JsonUtil.toJson(text));
        when(journal.recordedTokens()).thenReturn(110L);
        when(journal.recover(eq(StageCode.WRITING), eq(1), anyString()))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(JsonUtil.toJson(Map.of("text", text)), checkedHash));
        when(journal.recover(StageCode.CRITIC, 1, checkedHash))
                .thenReturn(new CreationPipelineService.CandidateCheckpoint(JsonUtil.toJson(report(true, 8)), checkedHash));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());

        var result = serviceWithSafetyLayers().runCandidate(42L, candidateSnapshot(), journal);

        assertEquals(text, result.result().text());
        assertEquals(SafetyDisposition.PASSED, result.result().safetyDisposition());
        assertEquals(110, result.usage().getTotalTokens());
        verify(ruleChecker).check(argThat(context -> text.equals(context.getDraft())));
        verify(safetyAudit).record(eq(1L), eq("POST"), anyString(), eq("PASS"), anyString());
        verifyNoInteractions(writerAgent, criticAgent);
        verify(creationTaskService, never()).sumBookTokens(anyLong());
        verify(journal, never()).write(eq(StageCode.WRITING), anyInt(), any(), anyLong(), any(), any());
    }

    @Test
    void candidateRecoveryIgnoresMismatchedArtifactAndReviewHashes() {
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(journal.recover(eq(StageCode.WRITING), eq(1), anyString())).thenReturn(
                new CreationPipelineService.CandidateCheckpoint("{\"text\":\"旧稿\"}", "wrong"));
        when(journal.recover(eq(StageCode.CRITIC), eq(1), anyString())).thenReturn(
                new CreationPipelineService.CandidateCheckpoint(JsonUtil.toJson(report(true, 9)), "different draft"));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("重新写成的稿件", 60L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 20L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());

        var result = serviceWithSafetyLayers().runCandidate(42L, candidateSnapshot(), journal);

        assertEquals("重新写成的稿件", result.result().text());
        assertEquals(80, result.usage().getTotalTokens());
        verify(criticAgent).review(argThat(context -> "重新写成的稿件".equals(context.getDraft())));
    }

    @Test
    void candidateRetainsSafetyDispositionWhenRepairStillRequiresManualReview() {
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他被肢解了", 90L));
        when(writerAgent.rewrite(any(), anyString(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他还是被肢解了", 45L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 10L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());

        assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> serviceWithSafetyLayers().runCandidate(42L, candidateSnapshot(), journal));

        verify(criticAgent).review(any());
        verify(journal).write(eq(StageCode.WRITING), anyInt(),
                argThat(artifact -> "MANUAL_REVIEW".equals(((Map<?, ?>) artifact).get("action"))),
                eq(45L), eq("他还是被肢解了"), anyString());
        verifyNoInteractions(plotThreadService, outlineStoreService);
    }

    @Test
    void candidateRejectsEmptyWriterOutputBeforeReview() {
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("   ", 7L));

        assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> serviceWithSafetyLayers().runCandidate(42L, candidateSnapshot(), journal));

        verify(journal).write(eq(StageCode.WRITING), anyInt(), eq(Map.of("reason", "EMPTY_DRAFT")), eq(7L), isNull(), isNull());
        verifyNoInteractions(criticAgent, ruleChecker, plotThreadService);
    }

    @Test
    void candidateRejectsAnUnresolvedBlockingRuleAfterBoundedRewrites() {
        var journal = mock(CreationPipelineService.CandidateJournal.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("来到渡口", 20L));
        when(writerAgent.rewrite(any(), anyString(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("仍在渡口", 20L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 10L));
        var blocking = new RuleCheckResult();
        blocking.addBlocking(RuleViolation.of("RC-01", RuleSeverity.HIGH, RuleStage.DRAFT,
                "事实冲突", "保持事实", false));
        when(ruleChecker.check(any())).thenReturn(blocking);

        assertThrows(CreationPipelineService.CandidateRejected.class,
                () -> serviceWithSafetyLayers().runCandidate(42L, candidateSnapshot(), journal));

        verify(writerAgent, times(2)).rewrite(any(), anyString(), any(), eq(1), any());
        verify(ruleChecker, times(3)).check(any());
        verifyNoInteractions(plotThreadService, outlineStoreService);
    }

    @Test
    void previewRepairsButSkipsAuditAndPlotLedger() {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他被肢解了", 100L));
        when(writerAgent.rewrite(any(), contains("肢解"), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他战死了", 80L));

        serviceWithGate().runAsync(1L, previewRequest(CreationMode.FAST));

        // 修复式改写不可让渡，但审计/人审/伏笔账本在预览里一律不写
        verify(writerAgent).rewrite(any(), contains("肢解"), any(), eq(1), any());
        verify(safetyAudit, never()).record(any(), any(), any(), any(), any());
        verify(plotThreadService, never()).extractInlinePlotMarks(anyString());
        verify(creationTaskService).completeTask(eq(1L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void previewStillEnqueuesNothingWhenRepairFails() {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("他被肢解了", 100L));
        when(writerAgent.rewrite(any(), anyString(), any(), eq(1), any()))
                .thenReturn(new WriterAgent.WriteResult("他仍被肢解", 70L));

        serviceWithGate().runAsync(1L, previewRequest(CreationMode.FAST));

        verify(safetyAudit, never()).record(any(), any(), any(), eq("MANUAL_REVIEW"), any());
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) ->
                a.getRound() == 95 && Boolean.TRUE.equals(((Map<?, ?>) a.getArtifact()).get("preview"))));
    }

    @Test
    void previewRefinedKeepsPlanningArtifactButSkipsOutlineLedger() {
        ChapterOutline outline = outline();
        outline.setSynopsis("雪夜归山，铸钟坊重开炉。");
        stubWriterContext();
        stubCriticContext();
        stubPlannerContext();
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline, 80L));
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("原稿", 100L));
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(report(true, 8), 40L));
        when(polisherAgent.polish(anyString(), any(), any(), any()))
                .thenReturn(new PolisherAgent.PolishResult("润色终稿", 60L));
        when(criticAgent.verifyPolish(any(), anyString()))
                .thenReturn(new CriticAgent.ReviewResult(report(true, 9), 30L));

        service.runAsync(1L, previewRequest(CreationMode.REFINED));

        verify(outlineStoreService, never()).saveOutline(any(), any(), any());
        verify(artifactMapper).insert(argThat((CreationStageArtifact a) ->
                "PLANNING".equals(a.getStage()) && a.getRound() == 1));
        verify(plotThreadService, never()).applyPlotOperations(any(), any(), any());
        verify(creationTaskService).completeTask(eq(1L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void previewFillsDefaultIntentWhenUserInputBlank() {
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));

        PipelineRequest req = previewRequest(CreationMode.FAST);
        service.runAsync(1L, req);

        assertTrue(req.getUserInput() != null && !req.getUserInput().isBlank(),
                "预览空想法须由服务端补默认意图");
        verify(creationTaskService).completeTask(eq(1L), eq(false), anyInt(), anyLong(), any());
    }

    @Test
    void completedStageEventCarriesTaskId() throws Exception {
        when(creationTaskService.createRunningTask(any(), any(), any(), any())).thenReturn(77L);
        stubWriterContext();
        when(writerAgent.write(any(), any())).thenReturn(new WriterAgent.WriteResult("正文", 100L));

        List<ServerSentEvent<String>> events = runAndCollect(request(CreationMode.FAST));

        StageEvent completed = stageEvents(events).stream()
                .filter(s -> "COMPLETED".equals(s.getCode())).findFirst().orElseThrow();
        assertEquals(77L, completed.getTaskId());
    }
}
