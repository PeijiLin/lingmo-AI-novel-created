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

/**
 * Writer/Critic/Extraction 经 LlmGateway 取模型：主通道走 PIPELINE、
 * 冻结证据/整书通道走 BOOK_LEDGER；Critic 的异源覆盖（resolveCriticModel）
 * 仍在网关返回的模型之上生效，路由收敛不改变该决策。
 */
class GatewayRoutingAgentsTest {

    private LlmGateway gatewayReturning(ChatModel main, ChatModel book) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(main);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(book);
        return gateway;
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
    void criticAgentRoutesMainAndCandidateViaGateway() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class), mock(ChatModel.class));

        // 异源模型未配置（properties 默认为空）时应回退网关模型本身，装配不触网
        new CriticAgent(gateway, mock(RagAdvisorFactory.class), mock(ModelCallLog.class),
                new PipelineCriticModelProperties(), "sk-main", "https://example.invalid");

        verify(gateway).chatModel(ModelTask.PIPELINE);
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER);
    }
}
