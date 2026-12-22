package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.common.config.ChatClientConfig;
import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.worldstate.service.CitationLinkService;
import com.linpj.novel.create.module.worldstate.service.PendingAssertionService;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatModel;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;

/** L2 网关与默认 ChatClient beanAsm：生产装配经网关取 PIPELINE 模型（测试装配构造器不变）。 */
class L2GatewayRoutingTest {

    private LlmGateway gatewayReturning(ChatModel main) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(main);
        return gateway;
    }

    @Test
    void writerL2GatewayRoutesViaGateway() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new WriterL2Gateway(gateway, mock(ModelCallLog.class), mock(AgentRuntime.class),
                new AutonomyProperties(), mock(WriterAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class));
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }

    @Test
    void plannerL2GatewayRoutesViaGateway() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new PlannerL2Gateway(gateway, mock(ModelCallLog.class), mock(AgentRuntime.class),
                new AutonomyProperties(), mock(PlannerAgent.class), mock(PendingAssertionService.class));
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }

    @Test
    void criticL2GatewayRoutesViaGatewayWithCriticModelResolution() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new CriticL2Gateway(gateway, mock(ModelCallLog.class), mock(AgentRuntime.class),
                new AutonomyProperties(), mock(CriticAgent.class), mock(ToolReceiptService.class),
                mock(CitationLinkService.class), mock(PendingAssertionService.class),
                new PipelineCriticModelProperties(), "sk-main", "https://example.invalid");
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }

    @Test
    void chatClientConfigRoutesViaGateway() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        var client = new ChatClientConfig().chatClientInit(gateway, mock(MessageWindowChatMemory.class));
        assertNotNull(client);
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }
}
