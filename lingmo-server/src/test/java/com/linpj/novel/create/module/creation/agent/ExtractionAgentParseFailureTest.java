package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Extraction 响应空/解析失败不得静默降级为空抽取结果（否则定稿结算会把空账本标记为已处理）。
 */
class ExtractionAgentParseFailureTest {

    private ExtractionAgent agentReplying(String reply) {
        ChatModel model = mock(ChatModel.class);
        ChatResponse response = new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        when(model.call(any(Prompt.class))).thenReturn(response);
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        return new ExtractionAgent(gateway, mock(ModelCallLog.class));
    }

    @Test
    void extractChapterEmptyResponseThrowsInsteadOfReturningEmptyResult() {
        ExtractionAgent agent = agentReplying("");

        var ex = assertThrows(IllegalStateException.class,
                () -> agent.extractChapter("章节正文", "角色清单"));

        assertTrue(ex.getMessage() != null && ex.getMessage().contains("为空"), ex.getMessage());
    }

    @Test
    void extractChapterParseFailureThrowsInsteadOfReturningEmptyResult() {
        ExtractionAgent agent = agentReplying("这不是 JSON");

        var ex = assertThrows(IllegalStateException.class,
                () -> agent.extractChapter("章节正文", "角色清单"));

        assertTrue(ex.getMessage() != null && ex.getMessage().contains("解析失败"), ex.getMessage());
    }

    @Test
    void extractContinuityParseFailureThrowsInsteadOfReturningNull() {
        ExtractionAgent agent = agentReplying("这不是 JSON");

        var ex = assertThrows(IllegalStateException.class,
                () -> agent.extractContinuity("章节正文", 1, "第一日", "既有事实", List.of()));

        assertTrue(ex.getMessage() != null && ex.getMessage().contains("解析失败"), ex.getMessage());
    }
}
