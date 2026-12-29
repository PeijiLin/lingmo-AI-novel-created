package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.creation.agent.context.PromptAssembler;
import com.linpj.novel.create.module.creation.agent.runtime.AgentResult;
import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import com.linpj.novel.create.module.creation.agent.runtime.AgentTask;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.stage.PlanningStage;
import com.linpj.novel.create.module.creation.pipeline.stage.RuleCheckStage;
import com.linpj.novel.create.module.creation.pipeline.stage.StageArtifactStore;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterCriticLoop;
import com.linpj.novel.create.module.creation.pipeline.stage.WriterRetryExecutor;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService;
import com.linpj.novel.create.module.worldstate.service.CitationLinkService;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import com.linpj.novel.create.module.worldstate.service.PendingAssertionService;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.StoryDigestService;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * authorDirective 向 PlannerAgent 与 CriticAgent 透传及提示词渲染测试（Task 4）。
 */
class AuthorDirectivePropagationTest {

    private static final String DIRECTIVE = "让主角先隐忍不要摊牌";

    private ChatModel stubModel(String replyJson, List<Prompt> captured) {
        ChatModel model = mock(ChatModel.class);
        ChatResponse response = new ChatResponse(List.of(new Generation(new AssistantMessage(replyJson))));
        when(model.call(any(Prompt.class))).thenAnswer(inv -> {
            captured.add(inv.getArgument(0));
            return response;
        });
        return model;
    }

    private LlmGateway gateway(ChatModel model) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.CRITIC)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        return gateway;
    }

    private PlannerContext basePlannerContext() {
        PlannerContext context = new PlannerContext();
        context.setTitle("测试书");
        context.setUserInput("规划第一章");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("1 林岸");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("thread-1 悬念");
        context.setStyle("冷峻写实");
        return context;
    }

    private CriticContext baseCriticContext() {
        CriticContext context = new CriticContext();
        context.setDraft("待审正文片段");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("林岸：左臂中弹");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("thread-1 悬念");
        context.setUserInput("写对峙");
        Scene scene = new Scene();
        scene.setLocation("钢厂");
        scene.setConflict("对峙");
        scene.setOutcome("脱身");
        ChapterOutline outline = new ChapterOutline();
        outline.setChapterTitle("第一章");
        outline.setScenes(List.of(scene));
        context.setOutline(outline);
        return context;
    }

    @Test
    void plannerPrompt_includesAuthorDirective_whenNonBlank_andOmitsWhenBlank() {
        String json = "{\"chapterTitle\":\"第一章\",\"scenes\":[]}";

        // 1. Baseline (null) - legacy & assembler
        List<Prompt> legacyNull = new ArrayList<>();
        new PlannerAgent(gateway(stubModel(json, legacyNull)), mock(ModelCallLog.class))
                .plan(basePlannerContext());
        String baselineLegacyUser = legacyNull.get(0).getUserMessage().getText();

        List<Prompt> asmNull = new ArrayList<>();
        new PlannerAgent(gateway(stubModel(json, asmNull)), mock(ModelCallLog.class), new PromptAssembler(), true)
                .plan(basePlannerContext());
        String baselineAsmUser = asmNull.get(0).getUserMessage().getText();
        assertEquals(baselineLegacyUser, baselineAsmUser);
        assertFalse(baselineLegacyUser.contains("【作者本次创作指令】"));

        // 2. Blank ("   ") - byte-identical to baseline
        PlannerContext blankCtx = basePlannerContext();
        blankCtx.setAuthorDirective("   \n\t ");
        List<Prompt> legacyBlank = new ArrayList<>();
        new PlannerAgent(gateway(stubModel(json, legacyBlank)), mock(ModelCallLog.class))
                .plan(blankCtx);
        assertEquals(baselineLegacyUser, legacyBlank.get(0).getUserMessage().getText());

        List<Prompt> asmBlank = new ArrayList<>();
        new PlannerAgent(gateway(stubModel(json, asmBlank)), mock(ModelCallLog.class), new PromptAssembler(), true)
                .plan(blankCtx);
        assertEquals(baselineAsmUser, asmBlank.get(0).getUserMessage().getText());

        // 3. Non-blank directive - included in both legacy & assembler and parity preserved
        PlannerContext directedCtx = basePlannerContext();
        directedCtx.setAuthorDirective(DIRECTIVE);
        List<Prompt> legacyDirected = new ArrayList<>();
        new PlannerAgent(gateway(stubModel(json, legacyDirected)), mock(ModelCallLog.class))
                .plan(directedCtx);
        String legacyDirectedUser = legacyDirected.get(0).getUserMessage().getText();
        assertTrue(legacyDirectedUser.contains("【作者本次创作指令】"));
        assertTrue(legacyDirectedUser.contains(DIRECTIVE));

        List<Prompt> asmDirected = new ArrayList<>();
        new PlannerAgent(gateway(stubModel(json, asmDirected)), mock(ModelCallLog.class), new PromptAssembler(), true)
                .plan(directedCtx);
        String asmDirectedUser = asmDirected.get(0).getUserMessage().getText();
        assertEquals(legacyDirectedUser, asmDirectedUser, "带 authorDirective 的 Planner 装配与旧拼接 user prompt 须逐字一致");
    }

    @Test
    void criticPrompt_includesAuthorDirective_whenNonBlank_andOmitsWhenBlank() {
        String json = "{\"approved\":true,\"overallScore\":8,\"summary\":\"ok\",\"issues\":[],"
                + "\"dimensionScores\":{},\"readOnScore\":5}";
        PipelineCriticModelProperties props = new PipelineCriticModelProperties();

        // 1. Baseline (null) - legacy & assembler
        List<Prompt> legacyNull = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, legacyNull)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid")
                .review(baseCriticContext());
        String baselineLegacyUser = legacyNull.get(0).getUserMessage().getText();

        List<Prompt> asmNull = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, asmNull)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid", new PromptAssembler(), true)
                .review(baseCriticContext());
        String baselineAsmUser = asmNull.get(0).getUserMessage().getText();
        assertEquals(baselineLegacyUser, baselineAsmUser);
        assertFalse(baselineLegacyUser.contains("【作者本次创作指令】"));

        // 2. Blank ("   ") - byte-identical to baseline
        CriticContext blankCtx = baseCriticContext();
        blankCtx.setAuthorDirective("   \n ");
        List<Prompt> legacyBlank = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, legacyBlank)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid")
                .review(blankCtx);
        assertEquals(baselineLegacyUser, legacyBlank.get(0).getUserMessage().getText());

        List<Prompt> asmBlank = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, asmBlank)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid", new PromptAssembler(), true)
                .review(blankCtx);
        assertEquals(baselineAsmUser, asmBlank.get(0).getUserMessage().getText());

        // 3. Non-blank directive - included in both legacy & assembler and parity preserved
        CriticContext directedCtx = baseCriticContext();
        directedCtx.setAuthorDirective(DIRECTIVE);
        List<Prompt> legacyDirected = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, legacyDirected)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid")
                .review(directedCtx);
        String legacyDirectedUser = legacyDirected.get(0).getUserMessage().getText();
        assertTrue(legacyDirectedUser.contains("【作者本次创作指令】"));
        assertTrue(legacyDirectedUser.contains(DIRECTIVE));

        List<Prompt> asmDirected = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, asmDirected)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid", new PromptAssembler(), true)
                .review(directedCtx);
        String asmDirectedUser = asmDirected.get(0).getUserMessage().getText();
        assertEquals(legacyDirectedUser, asmDirectedUser, "带 authorDirective 的 Critic 装配与旧拼接 user prompt 须逐字一致");
    }

    @Test
    void planningStage_propagatesAuthorDirectiveIntoPlannerContext() {
        PlannerAgent plannerAgent = mock(PlannerAgent.class);
        CreationTaskService creationTaskService = mock(CreationTaskService.class);
        NodeCheckpointService checkpointService = mock(NodeCheckpointService.class);
        ChapterOutlineStoreService outlineStoreService = mock(ChapterOutlineStoreService.class);
        ContextAssemblyService contextAssemblyService = mock(ContextAssemblyService.class);
        StageArtifactStore artifactStore = mock(StageArtifactStore.class);
        ProgressEmitter emitter = mock(ProgressEmitter.class);

        PlanningStage stage = new PlanningStage(plannerAgent, null, null, creationTaskService, checkpointService,
                outlineStoreService, contextAssemblyService, artifactStore,
                new CandidateCheckpointStore(checkpointService), "PLANNING", (req, tid, outline, features) -> { });

        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setUserInput("续写本章");
        request.setAuthorDirective(DIRECTIVE);

        when(contextAssemblyService.assemblePlannerContext(request)).thenReturn(new PlannerContext());
        ChapterOutline outline = new ChapterOutline();
        outline.setScenes(List.of(new Scene()));
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(outline, 10L));

        stage.runPlanning(request, 42L, emitter, new StageUsage(), 4, Map.of());

        ArgumentCaptor<PlannerContext> captor = ArgumentCaptor.forClass(PlannerContext.class);
        verify(plannerAgent).plan(captor.capture());
        assertEquals(DIRECTIVE, captor.getValue().getAuthorDirective());
    }

    @Test
    void writerCriticLoop_propagatesAuthorDirectiveIntoCriticContext() {
        WriterAgent writerAgent = mock(WriterAgent.class);
        CriticAgent criticAgent = mock(CriticAgent.class);
        CreationTaskService creationTaskService = mock(CreationTaskService.class);
        ContextAssemblyService contextAssemblyService = mock(ContextAssemblyService.class);
        NodeCheckpointService checkpointService = mock(NodeCheckpointService.class);
        StageArtifactStore artifactStore = mock(StageArtifactStore.class);
        RuleCheckStage ruleCheckStage = mock(RuleCheckStage.class);
        ProgressEmitter emitter = mock(ProgressEmitter.class);

        WriterCriticLoop loop = new WriterCriticLoop(writerAgent, criticAgent, null, null, null,
                creationTaskService, contextAssemblyService, checkpointService, artifactStore,
                new CandidateCheckpointStore(checkpointService), new WriterRetryExecutor(writerAgent, null),
                ruleCheckStage, "WRITING:1", "CRITIC:1", 0.40, 96, 4);

        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setUserInput("续写本章");
        request.setAuthorDirective(DIRECTIVE);

        when(contextAssemblyService.assembleCriticContext(any(), any(), any()))
                .thenAnswer(inv -> new CriticContext());
        ReviewReport ok = new ReviewReport();
        ok.setApproved(true);
        ok.setOverallScore(8);
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(ok, 15L));
        when(criticAgent.compare(any(), any(), any())).thenReturn(new CriticAgent.CompareResult("A", "胜出", 10L));

        loop.reviewDraft(request, 42L, emitter, "CRITIC:1", "草稿内容", new ChapterOutline());
        ArgumentCaptor<CriticContext> reviewCaptor = ArgumentCaptor.forClass(CriticContext.class);
        verify(criticAgent).review(reviewCaptor.capture());
        assertEquals(DIRECTIVE, reviewCaptor.getValue().getAuthorDirective());

        loop.compareDrafts(request, new StageUsage(), new ChapterOutline(), "草稿A", "草稿B");
        ArgumentCaptor<CriticContext> compareCaptor = ArgumentCaptor.forClass(CriticContext.class);
        verify(criticAgent).compare(compareCaptor.capture(), any(), any());
        assertEquals(DIRECTIVE, compareCaptor.getValue().getAuthorDirective());
    }

    @Test
    void contextAssemblyService_propagatesAuthorDirectiveToPlannerAndCritic() {
        ContextAssemblyService service = new ContextAssemblyService(
                mock(CharacterCardsService.class),
                mock(BookInfoService.class),
                mock(StoryDigestService.class),
                mock(PlotThreadService.class),
                mock(CharacterStateService.class),
                mock(CharacterRelationshipsService.class),
                mock(BookChapterService.class),
                mock(WikiPageService.class));

        PipelineRequest request = new PipelineRequest();
        request.setBookId(1L);
        request.setChapterId(10L);
        request.setUserInput("继续写");
        request.setAuthorDirective(DIRECTIVE);

        PlannerContext plannerCtx = service.assemblePlannerContext(request);
        CriticContext criticCtx = service.assembleCriticContext(request, "草稿", null);

        assertEquals(DIRECTIVE, plannerCtx.getAuthorDirective());
        assertEquals(DIRECTIVE, criticCtx.getAuthorDirective());
    }

    @Test
    void criticCompare_includesAuthorDirectiveWhenNonBlank_andOmitsWhenBlank() {
        String json = "{\"winner\":\"A\",\"reason\":\"符合指令\"}";
        PipelineCriticModelProperties props = new PipelineCriticModelProperties();

        List<Prompt> baselineCaptured = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, baselineCaptured)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid")
                .compare(baseCriticContext(), "A稿", "B稿");
        String baselineUser = baselineCaptured.get(0).getUserMessage().getText();
        assertFalse(baselineUser.contains("【作者本次创作指令】"));

        CriticContext blankCtx = baseCriticContext();
        blankCtx.setAuthorDirective("   ");
        List<Prompt> blankCaptured = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, blankCaptured)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid")
                .compare(blankCtx, "A稿", "B稿");
        assertEquals(baselineUser, blankCaptured.get(0).getUserMessage().getText());

        CriticContext directedCtx = baseCriticContext();
        directedCtx.setAuthorDirective(DIRECTIVE);
        List<Prompt> directedCaptured = new ArrayList<>();
        new CriticAgent(gateway(stubModel(json, directedCaptured)), mock(RagAdvisorFactory.class),
                mock(ModelCallLog.class), props, "sk-main", "https://example.invalid")
                .compare(directedCtx, "A稿", "B稿");
        String directedUser = directedCaptured.get(0).getUserMessage().getText();
        assertTrue(directedUser.contains("【作者本次创作指令】"));
        assertTrue(directedUser.contains(DIRECTIVE));
    }

    @Test
    void l2Gateways_includeAuthorDirectiveWhenNonBlank_andOmitWhenBlank() {
        AutonomyProperties autonomy = new AutonomyProperties();
        autonomy.setEnabled(true);
        PipelineRequest request = new PipelineRequest();
        request.setBookId(10L);
        request.setChapterId(999L);
        request.setMode(CreationMode.REFINED);

        // PlannerL2Gateway: baseline vs directed (legacy & assembler)
        AgentRuntime pLegacyRt = mock(AgentRuntime.class);
        when(pLegacyRt.run(any())).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        PlannerL2Gateway pLegacyGw = new PlannerL2Gateway(null, pLegacyRt, autonomy,
                mock(PlannerAgent.class), mock(PendingAssertionService.class));
        pLegacyGw.plan(request, basePlannerContext(), 7L, "PLANNING:1", null);
        ArgumentCaptor<AgentTask> pCaptor = ArgumentCaptor.forClass(AgentTask.class);
        verify(pLegacyRt).run(pCaptor.capture());
        String pBaselineTask = pCaptor.getValue().taskPrompt();
        assertFalse(pBaselineTask.contains("【作者本次创作指令】"));

        PlannerContext pDirectedCtx = basePlannerContext();
        pDirectedCtx.setAuthorDirective(DIRECTIVE);
        AgentRuntime pDirectedRt = mock(AgentRuntime.class);
        when(pDirectedRt.run(any())).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        PlannerL2Gateway pDirectedGw = new PlannerL2Gateway(null, pDirectedRt, autonomy,
                mock(PlannerAgent.class), mock(PendingAssertionService.class));
        pDirectedGw.plan(request, pDirectedCtx, 7L, "PLANNING:1", null);
        ArgumentCaptor<AgentTask> pDirCaptor = ArgumentCaptor.forClass(AgentTask.class);
        verify(pDirectedRt).run(pDirCaptor.capture());
        String pDirectedTask = pDirCaptor.getValue().taskPrompt();
        assertTrue(pDirectedTask.contains("【作者本次创作指令】"));
        assertTrue(pDirectedTask.contains(DIRECTIVE));

        AgentRuntime pAsmRt = mock(AgentRuntime.class);
        when(pAsmRt.run(any())).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        PlannerL2Gateway pAsmGw = new PlannerL2Gateway(null, pAsmRt, autonomy,
                mock(PlannerAgent.class), mock(PendingAssertionService.class));
        pAsmGw.setAssemblerForTest(new PromptAssembler());
        pAsmGw.plan(request, pDirectedCtx, 7L, "PLANNING:1", null);
        ArgumentCaptor<AgentTask> pAsmCaptor = ArgumentCaptor.forClass(AgentTask.class);
        verify(pAsmRt).run(pAsmCaptor.capture());
        assertEquals(pDirectedTask, pAsmCaptor.getValue().taskPrompt());

        // CriticL2Gateway: baseline vs directed (legacy & assembler)
        AgentRuntime cLegacyRt = mock(AgentRuntime.class);
        when(cLegacyRt.run(any())).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        CriticL2Gateway cLegacyGw = new CriticL2Gateway(null, cLegacyRt, autonomy,
                mock(CriticAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class));
        cLegacyGw.review(request, baseCriticContext(), 7L, "CRITIC:1", null);
        ArgumentCaptor<AgentTask> cCaptor = ArgumentCaptor.forClass(AgentTask.class);
        verify(cLegacyRt).run(cCaptor.capture());
        String cBaselineTask = cCaptor.getValue().taskPrompt();
        assertFalse(cBaselineTask.contains("【作者本次创作指令】"));

        CriticContext cDirectedCtx = baseCriticContext();
        cDirectedCtx.setAuthorDirective(DIRECTIVE);
        AgentRuntime cDirectedRt = mock(AgentRuntime.class);
        when(cDirectedRt.run(any())).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        CriticL2Gateway cDirectedGw = new CriticL2Gateway(null, cDirectedRt, autonomy,
                mock(CriticAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class));
        cDirectedGw.review(request, cDirectedCtx, 7L, "CRITIC:1", null);
        ArgumentCaptor<AgentTask> cDirCaptor = ArgumentCaptor.forClass(AgentTask.class);
        verify(cDirectedRt).run(cDirCaptor.capture());
        String cDirectedTask = cDirCaptor.getValue().taskPrompt();
        assertTrue(cDirectedTask.contains("【作者本次创作指令】"));
        assertTrue(cDirectedTask.contains(DIRECTIVE));

        AgentRuntime cAsmRt = mock(AgentRuntime.class);
        when(cAsmRt.run(any())).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        CriticL2Gateway cAsmGw = new CriticL2Gateway(null, cAsmRt, autonomy,
                mock(CriticAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class));
        cAsmGw.setAssemblerForTest(new PromptAssembler());
        cAsmGw.review(request, cDirectedCtx, 7L, "CRITIC:1", null);
        ArgumentCaptor<AgentTask> cAsmCaptor = ArgumentCaptor.forClass(AgentTask.class);
        verify(cAsmRt).run(cAsmCaptor.capture());
        assertEquals(cDirectedTask, cAsmCaptor.getValue().taskPrompt());
    }
}
