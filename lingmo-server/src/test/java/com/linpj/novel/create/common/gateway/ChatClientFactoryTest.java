package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.ai.chat.memory.ChatMemory.CONVERSATION_ID;

/**
 * ChatClientFactory 装配矩阵单测：录制 / 记忆 / 裸客户端三种形态各挂各的，互不串扰。
 */
class ChatClientFactoryTest {

    private static ChatModel stubModel() {
        ChatModel model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage("ok")))));
        return model;
    }

    @Test
    void recordedAttachesRecorderWithAgentName() {
        ModelCallLog log = mock(ModelCallLog.class);
        ChatClient client = ChatClientFactory.recorded(stubModel(), "TEST-AGENT", log);

        client.prompt().user("hi").call().chatResponse();

        verify(log).record(eq("TEST-AGENT"), any(), any(), anyLong(), any());
    }

    @Test
    void withMemoryPersistsConversationThroughAdvisor() {
        MessageWindowChatMemory memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        ChatClient client = ChatClientFactory.withMemory(stubModel(), memory);

        client.prompt().user("hi")
                .advisors(a -> a.param(CONVERSATION_ID, "conv-1"))
                .call().chatResponse();

        assertFalse(memory.get("conv-1").isEmpty());
    }

    @Test
    void plainWorksWithoutAdvisorsOrRecorder() {
        ChatClient client = ChatClientFactory.plain(stubModel());

        ChatResponse response = client.prompt().user("hi").call().chatResponse();

        assertNotNull(response);
        assertNotNull(response.getResult());
    }
}