package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.runtime.AgentResult;
import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.worldstate.service.CitationLinkService;
import com.linpj.novel.create.module.worldstate.service.PendingAssertionService;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;

/**
 * 用户自配模型路由（Task 5）：带用户引用的上下文必须经网关 (task, ref) 重载取用户模型；
 * 无引用/平台引用保持既有构造期平台客户端（存量路由测试断言不变）。
 */
class UserModelRoutingAgentsTest {

    private static final ModelRef USER_REF =
            new ModelRef(7L, CreationMode.REFINED, 5L, 2, "user-model-x");

    private ChatModel stubModel(String text) {
        var model = mock(ChatModel.class);
        var response = new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        when(model.call(any(Prompt.class))).thenReturn(response);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(response));
        return model;
    }

    private LlmGateway gateway(ChatModel platform, ChatModel user) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(platform);
        when(gateway.chatModel(ModelTask.CRITIC)).thenReturn(platform);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(platform);
        when(gateway.chatModel(ModelTask.PIPELINE, USER_REF)).thenReturn(user);
        when(gateway.chatModel(ModelTask.CRITIC, USER_REF)).thenReturn(user);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER, USER_REF)).thenReturn(user);
        return gateway;
    }

    private MessageWindowChatMemory realMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
    }

    private WriterContext writerContext(ModelRef ref) {
        var context = new WriterContext();
        context.setTitle("测试书");
        context.setChapterId(11L);
        context.setUserInput("续写");
        context.setModelRef(ref);
        return context;
    }

    @Test
    void writerUsesUserModelWhenRefPresentAndPlatformOtherwise() {
        var gateway = gateway(stubModel("PLATFORM-TEXT"), stubModel("USER-TEXT"));
        var writer = new WriterAgent(gateway, realMemory(), mock(RagAdvisorFactory.class));

        assertEquals("USER-TEXT", writer.write(writerContext(USER_REF), chunk -> { }).text());
        verify(gateway).chatModel(ModelTask.PIPELINE, USER_REF);

        assertEquals("PLATFORM-TEXT", writer.write(writerContext(null), chunk -> { }).text());
        // 第二次仍为平台：引用重载只应被调用一次（首写时）
        verify(gateway, times(1)).chatModel(ModelTask.PIPELINE, USER_REF);
    }

    @Test
    void plannerUsesUserModelWhenRefPresent() {
        String json = "{\"chapterTitle\":\"t\",\"scenes\":[]}";
        var gateway = gateway(stubModel(json), stubModel(json));
        var planner = new PlannerAgent(gateway, mock(ModelCallLog.class));

        var context = new PlannerContext();
        context.setTitle("测试书");
        context.setUserInput("规划");
        context.setModelRef(USER_REF);
        var result = planner.plan(context);

        assertEquals("t", result.outline().getChapterTitle());
        verify(gateway).chatModel(ModelTask.PIPELINE, USER_REF);
    }

    @Test
    void criticUsesUserModelAndOverridesPlatformHeteroWhenRefPresent() {
        String json = "{\"approved\":true,\"overallScore\":8,\"summary\":\"ok\","
                + "\"issues\":[],\"dimensionScores\":{},\"readOnScore\":5}";
        var gateway = gateway(stubModel(json), stubModel(json));
        var hetero = new PipelineCriticModelProperties();
        hetero.setModel("hetero-platform-model");
        var critic = new CriticAgent(gateway, mock(RagAdvisorFactory.class), mock(ModelCallLog.class),
                hetero, "sk-main", "https://example.invalid");

        var context = new CriticContext();
        context.setDraft("正文");
        context.setModelRef(USER_REF);
        var result = critic.review(context);

        assertTrue(result.report().isApproved());
        verify(gateway).chatModel(ModelTask.CRITIC, USER_REF);

        var candidate = new CriticContext();
        candidate.setDraft("候选正文");
        candidate.setFrozenEvidence("冻结证据");
        candidate.setModelRef(USER_REF);
        assertTrue(critic.review(candidate).report().isApproved());
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER, USER_REF);
    }

    @Test
    void polisherRefOverloadUsesUserModel() {
        var gateway = gateway(stubModel("POLISH-PLATFORM"), stubModel("POLISH-USER"));
        var polisher = new PolisherAgent(gateway);

        assertEquals("POLISH-USER", polisher.polish("草稿", null, USER_REF, chunk -> { }).text());
        verify(gateway).chatModel(ModelTask.PIPELINE, USER_REF);
        assertEquals("POLISH-PLATFORM", polisher.polish("草稿", null, chunk -> { }).text());
        verify(gateway, times(1)).chatModel(ModelTask.PIPELINE, USER_REF);
    }

    @Test
    void writerL2GatewayUsesUserModelWhenRefPresent() {
        var gateway = gateway(stubModel("P"), stubModel("U"));
        var runtime = mock(AgentRuntime.class);
        when(runtime.run(any())).thenReturn(new AgentResult.Degraded("test-stub", 0, 0));
        var l2 = new WriterL2Gateway(gateway, mock(ModelCallLog.class), runtime,
                new AutonomyProperties(), mock(WriterAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class));

        var request = new PipelineRequest();
        request.setMode(CreationMode.REFINED);
        request.setModelRef(USER_REF);
        var context = writerContext(USER_REF);
        l2.write(request, context, 1L, "WRITING:1", null);

        verify(gateway).chatModel(ModelTask.PIPELINE, USER_REF);
    }

    @Test
    void plannerL2GatewayUsesUserModelWhenRefPresent() {
        var gateway = gateway(stubModel("P"), stubModel("U"));
        var runtime = mock(AgentRuntime.class);
        when(runtime.run(any())).thenReturn(new AgentResult.Degraded("test-stub", 0, 0));
        var l2 = new PlannerL2Gateway(gateway, mock(ModelCallLog.class), runtime,
                new AutonomyProperties(), mock(PlannerAgent.class), mock(PendingAssertionService.class));

        var request = new PipelineRequest();
        request.setMode(CreationMode.REFINED);
        request.setModelRef(USER_REF);
        var context = new PlannerContext();
        context.setModelRef(USER_REF);
        l2.plan(request, context, 1L, "PLANNING:1", null);

        verify(gateway).chatModel(ModelTask.PIPELINE, USER_REF);
    }

    @Test
    void criticL2GatewayUsesUserModelWhenRefPresent() {
        var gateway = gateway(stubModel("P"), stubModel("U"));
        var runtime = mock(AgentRuntime.class);
        when(runtime.run(any())).thenReturn(new AgentResult.Degraded("test-stub", 0, 0));
        var l2 = new CriticL2Gateway(gateway, mock(ModelCallLog.class), runtime,
                new AutonomyProperties(), mock(CriticAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class),
                new PipelineCriticModelProperties(), "sk-main", "https://example.invalid");

        var request = new PipelineRequest();
        request.setMode(CreationMode.REFINED);
        request.setModelRef(USER_REF);
        var context = new CriticContext();
        context.setDraft("正文");
        context.setModelRef(USER_REF);
        var result = l2.review(request, context, 1L, "CRITIC:1", null);

        // Degraded 终态走 CriticL2 降级语义（通过报告），关键是模型已按引用解析
        assertTrue(result.report().isApproved());
        verify(gateway).chatModel(ModelTask.PIPELINE, USER_REF);
    }
}
