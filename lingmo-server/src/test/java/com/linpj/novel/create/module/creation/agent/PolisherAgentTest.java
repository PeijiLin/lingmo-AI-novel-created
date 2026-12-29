package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PolisherAgent 流式 usage 选项测试：默认开启 {@code streamUsage(true)}，关闭时不附带 options。
 */
class PolisherAgentTest {

    private ChatModel stubModel() {
        ChatModel model = mock(ChatModel.class);
        ChatResponse chunk = new ChatResponse(List.of(new Generation(new AssistantMessage("润色正文。"))));
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk));
        return model;
    }

    private LlmGateway gateway(ChatModel model) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        return gateway;
    }

    @Test
    void polishEnablesStreamUsageByDefault() {
        ChatModel model = stubModel();
        PolisherAgent agent = new PolisherAgent(gateway(model));

        agent.polish("待润色草稿", "克制冷峻", chunk -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        OpenAiChatOptions options = (OpenAiChatOptions) captor.getValue().getOptions();
        assertEquals(Boolean.TRUE, options.getStreamUsage(), "润色流式调用默认必须开启 streamUsage");
    }

    @Test
    void polishOmitsOptionsWhenStreamUsageDisabled() {
        ChatModel model = stubModel();
        PolisherAgent agent = new PolisherAgent(gateway(model));
        agent.setStreamUsageEnabledForTest(false);

        agent.polish("待润色草稿", null, chunk -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        assertNull(captor.getValue().getOptions(), "关闭 streamUsage 时不应附带 options");
    }
}
