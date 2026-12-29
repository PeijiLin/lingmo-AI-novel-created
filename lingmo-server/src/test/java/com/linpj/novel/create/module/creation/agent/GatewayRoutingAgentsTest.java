package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatModel;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;

/**
 * Writer/Critic/Extraction 经 LlmGateway 取模型：主通道走 PIPELINE、
 * 常规 Critic 走 CRITIC（60s 独立通道）、冻结证据/整书通道走 BOOK_LEDGER（120s 单次尝试）；
 * Critic 的异源覆盖（resolveCriticModel）仍在网关返回的模型之上生效。
 */
class GatewayRoutingAgentsTest {

    private LlmGateway gatewayReturning(ChatModel main, ChatModel book) {
        return gatewayReturning(main, mock(ChatModel.class), book);
    }

    private LlmGateway gatewayReturning(ChatModel main, ChatModel critic, ChatModel book) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(main);
        when(gateway.chatModel(ModelTask.CRITIC)).thenReturn(critic);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(book);
        return gateway;
    }

    private ChatModel stubJsonModel() {
        ChatModel model = mock(ChatModel.class);
        String json = "{\"approved\":true,\"overallScore\":8,\"summary\":\"ok\",\"issues\":[],"
                + "\"dimensionScores\":{},\"readOnScore\":5}";
        when(model.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(json)))));
        return model;
    }

    @Test
    void writerAgentRoutesMainAndCandidateViaGateway() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class), mock(ChatModel.class));

        new WriterAgent(gateway, mock(MessageWindowChatMemory.class), mock(RagAdvisorFactory.class));

        verify(gateway).chatModel(ModelTask.PIPELINE);
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER);
    }

    @Test
    void extractionAgentRoutesMainAndBookViaGateway() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class), mock(ChatModel.class));

        new ExtractionAgent(gateway, mock(ModelCallLog.class));

        verify(gateway).chatModel(ModelTask.PIPELINE);
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER);
    }

    @Test
    void criticAgentRoutesNormalToCriticAndCandidateToBookLedgerViaGateway() {
        ChatModel main = stubJsonModel();
        ChatModel critic = stubJsonModel();
        ChatModel book = stubJsonModel();
        LlmGateway gateway = gatewayReturning(main, critic, book);

        // 异源模型未配置（properties 默认为空）时应回退网关模型本身，装配不触网
        CriticAgent agent = new CriticAgent(gateway, mock(RagAdvisorFactory.class), mock(ModelCallLog.class),
                new PipelineCriticModelProperties(), "sk-main", "https://example.invalid");

        verify(gateway).chatModel(ModelTask.CRITIC);
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER);
        verify(gateway, never()).chatModel(ModelTask.PIPELINE);

        CriticContext normal = new CriticContext();
        normal.setDraft("普通章节正文");
        agent.review(normal);
        verify(critic).call(any(Prompt.class));
        verify(book, never()).call(any(Prompt.class));

        CriticContext candidate = new CriticContext();
        candidate.setDraft("候选章节正文");
        candidate.setFrozenEvidence("冻结证据");
        agent.review(candidate);
        verify(book).call(any(Prompt.class));
    }
}
