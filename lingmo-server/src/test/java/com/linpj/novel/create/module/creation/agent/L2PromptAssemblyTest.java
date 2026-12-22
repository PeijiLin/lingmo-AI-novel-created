package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.context.PromptAssembler;
import com.linpj.novel.create.module.creation.agent.runtime.AgentResult;
import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import com.linpj.novel.create.module.creation.agent.runtime.AgentTask;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.worldstate.service.CitationLinkService;
import com.linpj.novel.create.module.worldstate.service.PendingAssertionService;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L2 Gateway + Polisher 装配 parity 测试（P1 Task 9）：同一上下文下旧拼接与装配器输出逐字一致，
 * L2 模式回填 manifest（Polisher 无 Context 载体只验输出）。
 */
class L2PromptAssemblyTest {

    /** 自主性全开配置（L2 矩阵命中） */
    private AutonomyProperties autonomy() {
        var autonomy = new AutonomyProperties();
        autonomy.setEnabled(true);
        return autonomy;
    }

    /** 捕获 AgentRuntime 收到的任务（system/task 文本比对） */
    private AgentTask captureTask(AgentRuntime runtime) {
        var captor = ArgumentCaptor.forClass(AgentTask.class);
        org.mockito.Mockito.verify(runtime).run(captor.capture());
        return captor.getValue();
    }

    /** 全字段写作上下文 */
    private WriterContext writerContext() {
        var context = new WriterContext();
        context.setChapterId(1L);
        context.setTitle("测试书");
        context.setUserInput("写对峙");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("林岸：左臂中弹");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("悬念");
        context.setStyle("冷峻写实");
        var scene = new Scene();
        scene.setLocation("钢厂");
        scene.setConflict("对峙");
        scene.setOutcome("脱身");
        var outline = new ChapterOutline();
        outline.setChapterTitle("第一章");
        outline.setScenes(List.of(scene));
        context.setOutline(outline);
        return context;
    }

    private PipelineRequest request() {
        var request = new PipelineRequest();
        request.setBookId(10L);
        request.setChapterId(999L);
        request.setMode(CreationMode.REFINED);
        request.setUserInput("写林岸出院后的对峙");
        return request;
    }

    @Test
    void writerL2TaskPromptParity() {
        var legacyRuntime = mock(AgentRuntime.class);
        when(legacyRuntime.run(any(AgentTask.class))).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        var legacy = new WriterL2Gateway(null, legacyRuntime, autonomy(), mock(WriterAgent.class),
                mock(ToolReceiptService.class), mock(CitationLinkService.class),
                mock(PendingAssertionService.class));
        legacy.write(request(), writerContext(), 7L, "WRITING:1", null);
        var legacyTask = captureTask(legacyRuntime);

        var assemblerRuntime = mock(AgentRuntime.class);
        when(assemblerRuntime.run(any(AgentTask.class))).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        var assemblerGateway = new WriterL2Gateway(null, assemblerRuntime, autonomy(), mock(WriterAgent.class),
                mock(ToolReceiptService.class), mock(CitationLinkService.class),
                mock(PendingAssertionService.class));
        assemblerGateway.setAssemblerForTest(new PromptAssembler());
        var context = writerContext();
        assemblerGateway.write(request(), context, 7L, "WRITING:1", null);
        var assemblerTask = captureTask(assemblerRuntime);

        assertEquals(legacyTask.systemPrompt(), assemblerTask.systemPrompt());
        assertEquals(legacyTask.taskPrompt(), assemblerTask.taskPrompt());
        assertNotNull(context.getPromptManifest());
        assertEquals("writer-l2", context.getPromptManifest().agent());
    }

    /** 审查上下文 */
    private CriticContext criticContext() {
        var context = new CriticContext();
        context.setDraft("待审正文");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("林岸：左臂中弹");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("thread-1");
        context.setUserInput("写对峙");
        var scene = new Scene();
        scene.setLocation("钢厂");
        scene.setConflict("对峙");
        scene.setOutcome("脱身");
        var outline = new ChapterOutline();
        outline.setChapterTitle("第一章");
        outline.setScenes(List.of(scene));
        context.setOutline(outline);
        return context;
    }

    @Test
    void criticL2TaskPromptParity() {
        var legacyRuntime = mock(AgentRuntime.class);
        when(legacyRuntime.run(any(AgentTask.class))).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        var legacy = new CriticL2Gateway(null, legacyRuntime, autonomy(), mock(CriticAgent.class),
                mock(ToolReceiptService.class), mock(CitationLinkService.class),
                mock(PendingAssertionService.class));
        legacy.review(request(), criticContext(), 7L, "CRITIC:1", null);
        var legacyTask = captureTask(legacyRuntime);

        var assemblerRuntime = mock(AgentRuntime.class);
        when(assemblerRuntime.run(any(AgentTask.class))).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        var assemblerGateway = new CriticL2Gateway(null, assemblerRuntime, autonomy(), mock(CriticAgent.class),
                mock(ToolReceiptService.class), mock(CitationLinkService.class),
                mock(PendingAssertionService.class));
        assemblerGateway.setAssemblerForTest(new PromptAssembler());
        var context = criticContext();
        assemblerGateway.review(request(), context, 7L, "CRITIC:1", null);
        var assemblerTask = captureTask(assemblerRuntime);

        assertEquals(legacyTask.systemPrompt(), assemblerTask.systemPrompt());
        assertEquals(legacyTask.taskPrompt(), assemblerTask.taskPrompt());
        assertNotNull(context.getPromptManifest());
        assertEquals("critic-l2", context.getPromptManifest().agent());
    }

    @Test
    void plannerL2TaskPromptParity() {
        var legacyRuntime = mock(AgentRuntime.class);
        when(legacyRuntime.run(any(AgentTask.class))).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        var legacy = new PlannerL2Gateway(null, legacyRuntime, autonomy(), mock(PlannerAgent.class),
                mock(PendingAssertionService.class));
        legacy.plan(request(), plannerContext(), 7L, "PLANNING:1", null);
        var legacyTask = captureTask(legacyRuntime);

        var assemblerRuntime = mock(AgentRuntime.class);
        when(assemblerRuntime.run(any(AgentTask.class))).thenReturn(new AgentResult.Degraded("stop", 0, 0));
        var assemblerGateway = new PlannerL2Gateway(null, assemblerRuntime, autonomy(), mock(PlannerAgent.class),
                mock(PendingAssertionService.class));
        assemblerGateway.setAssemblerForTest(new PromptAssembler());
        var context = plannerContext();
        assemblerGateway.plan(request(), context, 7L, "PLANNING:1", null);
        var assemblerTask = captureTask(assemblerRuntime);

        assertEquals(legacyTask.systemPrompt(), assemblerTask.systemPrompt());
        assertEquals(legacyTask.taskPrompt(), assemblerTask.taskPrompt());
        assertNotNull(context.getPromptManifest());
        assertEquals("planner-l2", context.getPromptManifest().agent());
    }

    /** 规划上下文 */
    private PlannerContext plannerContext() {
        var context = new PlannerContext();
        context.setTitle("测试书");
        context.setUserInput("规划第一章");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("1 林岸");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("thread-1");
        context.setStyle("冷峻写实");
        return context;
    }

    @Test
    void polisherPromptParity() {
        var legacyCaptured = new java.util.ArrayList<Prompt>();
        polisher(legacyCaptured, null).polish("待润色正文。", "冷峻写实", chunk -> { });
        var assemblerCaptured = new java.util.ArrayList<Prompt>();
        polisher(assemblerCaptured, new PromptAssembler()).polish("待润色正文。", "冷峻写实", chunk -> { });

        assertEquals(promptText(legacyCaptured), promptText(assemblerCaptured));
    }

    /** 桩网关 + 润色器（assembler=null 为旧拼接） */
    private PolisherAgent polisher(java.util.List<Prompt> captured, PromptAssembler assembler) {
        var model = mock(ChatModel.class);
        var response = new ChatResponse(List.of(new Generation(new AssistantMessage("润色后正文。"))));
        when(model.stream(any(Prompt.class))).thenAnswer(inv -> {
            captured.add(inv.getArgument(0));
            return Flux.just(response);
        });
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        var polisher = new PolisherAgent(gateway);
        if (assembler != null) {
            polisher.setAssemblerForTest(assembler);
        }
        return polisher;
    }

    /** 最后一次 Prompt 的全部消息文本拼接 */
    private String promptText(java.util.List<Prompt> captured) {
        StringBuilder sb = new StringBuilder();
        for (Message message : captured.get(captured.size() - 1).getInstructions()) {
            sb.append(message.getText()).append('\n');
        }
        return sb.toString();
    }
}

