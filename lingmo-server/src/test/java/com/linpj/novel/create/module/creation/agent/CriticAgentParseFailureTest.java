package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Critic 结构化响应解析失败时的降级语义（Spring AI 1.1.2 的 BeanOutputConverter 解析失败会抛
 * RuntimeException 而非返回 null，必须在 Agent 内兜底，否则既有降级分支不可达）。
 */
class CriticAgentParseFailureTest {

    private CriticAgent criticReplying(String reply) {
        ChatModel model = mock(ChatModel.class);
        ChatResponse response = new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        when(model.call(any(Prompt.class))).thenReturn(response);
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.CRITIC)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        return new CriticAgent(gateway, mock(RagAdvisorFactory.class), mock(ModelCallLog.class),
                new PipelineCriticModelProperties(), "sk-main", "https://example.invalid");
    }

    private CriticContext context() {
        CriticContext context = new CriticContext();
        context.setDraft("待审正文");
        return context;
    }

    @Test
    void reviewParseFailureDegradesToPassWithSummary() {
        CriticAgent critic = criticReplying("这不是合法的 JSON 报告");

        CriticAgent.ReviewResult result = critic.review(context());

        assertTrue(result.report().isApproved(), "非候选审查解析失败按既有设计降级为通过（避免误改）");
        assertEquals(7, result.report().getOverallScore());
        assertTrue(result.report().getSummary().contains("解析失败"),
                "降级报告需显式记录解析失败: " + result.report().getSummary());
    }

    @Test
    void verifyPolishParseFailureConservativelyRejects() {
        CriticAgent critic = criticReplying("not json");

        CriticAgent.ReviewResult result = critic.verifyPolish(context(), "原稿正文");

        assertFalse(result.report().isApproved(), "润色复核解析失败必须保守判未通过（回退原稿）");
        assertTrue(result.report().getSummary().contains("解析失败"),
                result.report().getSummary());
    }

    @Test
    void compareParseFailureConservativelyKeepsTie() {
        CriticAgent critic = criticReplying("not json");

        CriticAgent.CompareResult result = critic.compare(context(), "A 稿", "B 稿");

        assertEquals("TIE", result.winner(), "判优解析失败必须保守判 TIE（保持擂主）");
    }
}
