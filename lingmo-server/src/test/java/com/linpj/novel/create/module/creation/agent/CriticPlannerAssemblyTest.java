package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.context.PromptAssembler;
import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;

/**
 * Critic/Planner 装配 parity 测试（P1 Task 3）：同一 Context 下旧拼接与装配器输出逐字全等，
 * 且装配模式回填 manifest（共享事实块收敛后文案不变）。
 */
class CriticPlannerAssemblyTest {

    /** 桩模型：按固定 JSON 回复并把调用 Prompt 记入列表 */
    private ChatModel stubModel(String replyJson, java.util.List<Prompt> captured) {
        var model = mock(ChatModel.class);
        var response = new ChatResponse(List.of(new Generation(new AssistantMessage(replyJson))));
        when(model.call(any(Prompt.class))).thenAnswer(inv -> {
            captured.add(inv.getArgument(0));
            return response;
        });
        return model;
    }

    /** 网关桩：平台/候选通道都回同一模型 */
    private LlmGateway gateway(ChatModel model) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.CRITIC)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        return gateway;
    }

    /** 最后一次 captured Prompt 的全部消息文本拼接 */
    private String promptText(java.util.List<Prompt> captured) {
        StringBuilder sb = new StringBuilder();
        for (Message message : captured.get(captured.size() - 1).getInstructions()) {
            sb.append(message.getText()).append('\n');
        }
        return sb.toString();
    }

    /** 带大纲的审查上下文 */
    private CriticContext criticContext() {
        var context = new CriticContext();
        context.setDraft("待审正文片段");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("林岸：左臂中弹");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("thread-1 悬念");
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

    private CriticAgent critic(ChatModel model, PromptAssembler assembler) {
        var props = new PipelineCriticModelProperties();
        var gateway = gateway(model);
        if (assembler == null) {
            return new CriticAgent(gateway, mock(RagAdvisorFactory.class), mock(ModelCallLog.class),
                    props, "sk-main", "https://example.invalid");
        }
        return new CriticAgent(gateway, mock(RagAdvisorFactory.class), mock(ModelCallLog.class),
                props, "sk-main", "https://example.invalid", assembler, true);
    }

    @Test
    void criticReviewPromptParity() {
        String json = "{\"approved\":true,\"overallScore\":8,\"summary\":\"ok\",\"issues\":[],"
                + "\"dimensionScores\":{},\"readOnScore\":5}";
        var legacyCaptured = new java.util.ArrayList<Prompt>();
        critic(stubModel(json, legacyCaptured), null).review(criticContext());
        String legacy = promptText(legacyCaptured);

        var assemblerCaptured = new java.util.ArrayList<Prompt>();
        var context = criticContext();
        critic(stubModel(json, assemblerCaptured), new PromptAssembler()).review(context);

        assertEquals(legacy, promptText(assemblerCaptured), "Critic 审查 prompt 须逐字一致");
        assertNotNull(context.getPromptManifest());
        assertEquals("critic", context.getPromptManifest().agent());
    }

    /** 带大纲的规划上下文 */
    private PlannerContext plannerContext() {
        var context = new PlannerContext();
        context.setTitle("测试书");
        context.setUserInput("规划第一章");
        context.setWorldSetting("架空都市");
        context.setCharacterInfo("1 林岸");
        context.setStoryDigest("上一章出院");
        context.setActivePlotThreads("thread-1 悬念");
        context.setStyle("冷峻写实");
        return context;
    }

    @Test
    void plannerPlanPromptParity() {
        String json = "{\"chapterTitle\":\"t\",\"scenes\":[]}";
        var legacyCaptured = new java.util.ArrayList<Prompt>();
        var legacyGateway = gateway(stubModel(json, legacyCaptured));
        new PlannerAgent(legacyGateway, mock(ModelCallLog.class)).plan(plannerContext());
        String legacy = promptText(legacyCaptured);

        var assemblerCaptured = new java.util.ArrayList<Prompt>();
        var assemblerGateway = gateway(stubModel(json, assemblerCaptured));
        var context = plannerContext();
        new PlannerAgent(assemblerGateway, mock(ModelCallLog.class), new PromptAssembler(), true).plan(context);

        assertEquals(legacy, promptText(assemblerCaptured), "Planner 规划 prompt 须逐字一致");
        assertNotNull(context.getPromptManifest());
        assertEquals("planner", context.getPromptManifest().agent());
    }
}
