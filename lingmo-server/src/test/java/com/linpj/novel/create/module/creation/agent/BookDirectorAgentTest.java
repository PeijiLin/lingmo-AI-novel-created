package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.runtime.AgentProtocol;
import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import com.linpj.novel.create.module.creation.agent.tool.ToolRegistry;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationPolicyResolver;
import com.linpj.novel.create.module.worldstate.entity.NovelAgentStep;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ChapterSlot;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.DecisionRole;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ExecutionIdentity;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Phase;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.Progress;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.worldstate.service.AgentStepService;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.tool.ToolCallback;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookDirectorAgentTest {
    private static final UUID CHAPTER = UUID.fromString("241a5dfa-90dc-4da8-9cfe-70767215da21");
    private static final String FP = "a".repeat(64);
    private static final long RUN_ID = 8;
    private static final long TASK_ID = 31;

    private AgentStepService stepService;
    private ToolReceiptService receiptService;
    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec spec;
    private ChatClient.CallResponseSpec callSpec;
    private final List<NovelAgentStep> ledger = new ArrayList<>();

    @BeforeEach
    void setUp() {
        stepService = mock(AgentStepService.class);
        receiptService = mock(ToolReceiptService.class);
        chatClient = mock(ChatClient.class);
        spec = mock(ChatClient.ChatClientRequestSpec.class);
        callSpec = mock(ChatClient.CallResponseSpec.class);

        when(chatClient.prompt()).thenReturn(spec);
        when(spec.messages(any(List.class))).thenReturn(spec);
        when(spec.toolCallbacks(any(ToolCallback[].class))).thenReturn(spec);
        when(spec.toolCallbacks(org.mockito.ArgumentMatchers.<List<ToolCallback>>any())).thenReturn(spec);
        when(spec.options(any())).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(stepService.stepsOf(anyLong(), anyString())).thenAnswer(inv -> new ArrayList<>(ledger));
        when(stepService.tokensUsed(anyLong(), anyString())).thenAnswer(inv ->
                ledger.stream().filter(s -> s.getTokens() != null).mapToLong(NovelAgentStep::getTokens).sum());
        when(stepService.recordStep(anyLong(), anyString(), anyInt(), anyString(),
                any(), any(), anyString(), anyInt(), any())).thenAnswer(inv -> {
            NovelAgentStep step = new NovelAgentStep();
            step.setId((long) (ledger.size() + 1));
            step.setRunId(inv.getArgument(0));
            step.setNodeId(inv.getArgument(1));
            step.setStepNo(inv.getArgument(2));
            step.setKind(inv.getArgument(3));
            step.setDecision(inv.getArgument(4));
            step.setReceiptId(inv.getArgument(5));
            step.setStatus(inv.getArgument(6));
            step.setTokens(inv.getArgument(7));
            ledger.add(step);
            return step.getId();
        });
    }

    @ParameterizedTest
    @EnumSource(BookCreationAction.class)
    void standInModelDrivesEveryDirectorAction(BookCreationAction action) {
        script(finish(decision(action)));

        var decision = agent().decide(context());

        assertEquals(action, decision.action());
        assertEquals(7, decision.expectedBlackboardRevision());
        assertEquals(FP, decision.inputFingerprint());
    }

    @Test
    void promptLimitsRefinementToOnePassPerChapter() {
        String prompt = BookDirectorAgent.systemPrompt();
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("同一章最多细化一次"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("完整章卡无需细化"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("细化载荷至少包含"));
    }

    @Test
    void systemPromptDocumentsAskAuthorOptionsContract() {
        String prompt = BookDirectorAgent.systemPrompt();
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("ASK_AUTHOR 载荷契约"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("2–4 项互斥方案"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("至多标一个 recommended"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("不要就同一问题再次 ASK_AUTHOR"));
    }

    @Test
    void taskPromptRendersStructuredAuthorReply() {
        var reply = new BookCreationDecisionContext.AuthorReply(
                UUID.fromString("a0c6b43b-14e1-4b05-8a99-1817d479bb68"),
                BookCreationDecisionContext.ReplyType.ANSWER, "补充A\n对话补充：门先虚掩", "window", "改细节：从窗翻入");

        String prompt = BookDirectorAgent.taskPrompt(context(reply));

        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("【作者答复】"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("window"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("改细节：从窗翻入"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("补充A"));
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("不要就同一问题再次 ASK_AUTHOR"));
    }

    @Test
    void taskPromptOmitsAuthorReplySectionWithoutReply() {
        String prompt = BookDirectorAgent.taskPrompt(context());

        org.junit.jupiter.api.Assertions.assertFalse(prompt.contains("【作者答复】"));
    }

    @Test
    void unknownActionFailsStrictlyInsteadOfFallingBack() {
        script(finish("{\"action\":\"WRITE_ANYTHING\",\"expectedBlackboardRevision\":7,"
                + "\"inputFingerprint\":\"" + FP + "\",\"reason\":\"越权\"}"));

        assertThrows(BookAgentStrictOutcomes.StrictContractException.class, () -> agent().decide(context()));
    }

    @Test
    void missingFingerprintIsRejectedByTheContract() {
        script(finish("{\"action\":\"GENERATE_NEXT\",\"expectedBlackboardRevision\":7,\"reason\":\"缺指纹\"}"));

        assertThrows(BookAgentStrictOutcomes.StrictContractException.class, () -> agent().decide(context()));
    }

    @Test
    void invalidToolDeliverableFallsBackToDirectJsonDecision() {
        // 工具循环两次交付均无效（契约失败 + 修复步纯文本）→ 单轮直答返回纯 JSON 决策
        script(
                finish("{\"decision\":\"GENERATE_NEXT\"}"),
                finish("{\"decision\":\"仍然不对\"}"),
                text("```json\n" + decision(BookCreationAction.GENERATE_NEXT) + "\n```"));
        when(spec.system(anyString())).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);

        var decision = agent().decide(context());

        assertEquals(BookCreationAction.GENERATE_NEXT, decision.action());
        assertEquals(FP, decision.inputFingerprint());
    }

    @Test
    void lenientParserNormalizesEmbellishedActionNames() {
        String embellished = "{\"action\":\"GENERATE_NEXT_EARLIEST_PENDING_CHAPTER\","
                + "\"expectedBlackboardRevision\":7,\"inputFingerprint\":\"" + FP + "\",\"reason\":\"依据黑板\"}";
        var decision = BookDirectorAgent.parseDecisionLenient(embellished);
        assertEquals(BookCreationAction.GENERATE_NEXT, decision.action());
        // 完全未知的动作仍拒绝（不被归一化放行）
        String unknown = "{\"action\":\"WRITE_ANYTHING\",\"expectedBlackboardRevision\":7,"
                + "\"inputFingerprint\":\"" + FP + "\",\"reason\":\"越权\"}";
        assertEquals(null, BookDirectorAgent.parseDecisionLenient(unknown));
    }

    @Test
    void garbledFingerprintCopyIsCorrectedWhenRevisionMatches() {
        String garbled = decision(BookCreationAction.GENERATE_NEXT).replace(FP, "0".repeat(64));
        script(finish(garbled));

        var decision = agent().decide(context());

        assertEquals(BookCreationAction.GENERATE_NEXT, decision.action());
        assertEquals(FP, decision.inputFingerprint());
        assertEquals(7, decision.expectedBlackboardRevision());
    }

    @Test
    void lenientParserUnwrapsNestedDecisionObject() {
        String nested = "{\"decision\":" + decision(BookCreationAction.FINISH) + "}";
        var decision = BookDirectorAgent.parseDecisionLenient(nested);
        assertEquals(BookCreationAction.FINISH, decision.action());
    }

    @Test
    void parseDropsExtraneousPayloadOnNoPayloadActions() {
        // 真实模型常给 GENERATE_NEXT 附带说明载荷与多余范围/候选字段（A7 复跑暴露）
        String embellished = "{\"action\":\"GENERATE_NEXT\",\"targetChapterKey\":\"" + CHAPTER + "\","
                + "\"targetRange\":{\"start\":1,\"end\":3},\"candidateRevision\":2,"
                + "\"expectedBlackboardRevision\":7,\"inputFingerprint\":\"" + FP + "\","
                + "\"payload\":{\"note\":\"从第1章开始\"},\"reason\":\"依据黑板\"}";
        var decision = BookDirectorAgent.parseDecision(embellished);
        assertEquals(BookCreationAction.GENERATE_NEXT, decision.action());
        assertEquals(null, decision.payload(), "无载荷动作丢弃模型说明性载荷");
        assertEquals(null, decision.targetRange(), "GENERATE_NEXT 丢弃多余范围");
        assertEquals(null, decision.candidateRevision(), "GENERATE_NEXT 丢弃多余候选版本");

        var finishDecision = BookDirectorAgent.parseDecision("{\"action\":\"FINISH\","
                + "\"expectedBlackboardRevision\":7,\"inputFingerprint\":\"" + FP + "\","
                + "\"payload\":{\"note\":\"完成\"},\"reason\":\"范围完成\"}");
        assertEquals(null, finishDecision.payload());
        assertEquals(null, finishDecision.targetChapterKey());
    }

    private BookDirectorAgent agent() {
        return new BookDirectorAgent(chatClient, new AgentRuntime(stepService, receiptService, new ToolRegistry()),
                6, 12_000, 120_000);
    }

    private void script(ChatResponse... responses) {
        List<ChatResponse> queue = List.of(responses);
        final int[] cursor = {0};
        org.mockito.Mockito.doAnswer(inv -> {
            if (cursor[0] >= queue.size()) {
                throw new IllegalStateException("模型替身脚本耗尽");
            }
            return queue.get(cursor[0]++);
        }).when(callSpec).chatResponse();
    }

    private static ChatResponse text(String content) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content(content).build())));
    }

    private static ChatResponse finish(String deliverable) {
        AssistantMessage message = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("f1", "function", AgentProtocol.FINISH_TOOL,
                        "{\"deliverable\":" + deliverable + "}")))
                .build();
        return new ChatResponse(List.of(new Generation(message)));
    }

    private static String decision(BookCreationAction action) {
        return "{\"action\":\"" + action.name() + "\",\"expectedBlackboardRevision\":7,"
                + "\"inputFingerprint\":\"" + FP + "\",\"reason\":\"依据黑板\","
                + (action == BookCreationAction.REWRITE_CHAPTER ? "\"candidateRevision\":1," : "")
                + "\"payload\":{}}";
    }

    private static BookCreationDecisionContext context() {
        return context(null);
    }

    private static BookCreationDecisionContext context(BookCreationDecisionContext.AuthorReply reply) {
        var policy = new BookCreationPolicyResolver(true)
                .resolveForNewRun(BookExecutionMode.AUTONOMOUS, CreationMode.STANDARD);
        var identity = new ExecutionIdentity(TASK_ID, RUN_ID, CreationTaskKind.BOOK_DIRECTOR, 1);
        return new BookCreationDecisionContext(5, RUN_ID, identity, DecisionRole.DIRECTOR, policy, 2, null, 7, FP,
                new OrdinalRange(1, 1), new ChapterSlot(CHAPTER, 1, 1),
                new Progress(Phase.FIRST_TRIAL, false, false, false), 5_000L, null, reply);
    }
}

