package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService;
import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;

/**
 * 剩余主通道 Agent（Planner/WikiCurator/Polisher/BookDirector 生产装配）
 * 经网关取 PIPELINE 模型；整书导演的账本通道语义在 AgentRuntime/BookBlackboard 层，
 * 模型本身仍为现状主模型不变。
 */
class GatewayRoutingAgentsRemainingTest {

    private LlmGateway gatewayReturning(ChatModel main) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(main);
        return gateway;
    }

    @Test
    void plannerAgentRoutesViaGatewayPipeline() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new PlannerAgent(gateway, mock(ModelCallLog.class));
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }

    @Test
    void wikiCuratorAgentRoutesViaGatewayPipeline() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new WikiCuratorAgent(gateway, mock(ModelCallLog.class));
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }

    @Test
    void polisherAgentRoutesViaGatewayPipeline() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new PolisherAgent(gateway);
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }

    @Test
    void bookDirectorAgentRoutesViaGatewayPipeline() {
        LlmGateway gateway = gatewayReturning(mock(ChatModel.class));
        new BookDirectorAgent(gateway, mock(ModelCallLog.class), mock(AgentRuntime.class),
                new BookDirectorProperties(), mock(BookBlackboardService.class));
        verify(gateway).chatModel(ModelTask.PIPELINE);
    }
}
