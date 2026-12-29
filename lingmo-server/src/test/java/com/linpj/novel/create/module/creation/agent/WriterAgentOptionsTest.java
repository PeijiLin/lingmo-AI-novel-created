package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Writer 流式调用选项合并与超时类型判定（Spring AI 1.1.2 加固）。
 */
class WriterAgentOptionsTest {

    private ChatModel stubModel() {
        ChatModel model = mock(ChatModel.class);
        ChatResponse chunk = new ChatResponse(List.of(new Generation(new AssistantMessage("正文。"))));
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk));
        return model;
    }

    private LlmGateway gateway(ChatModel model) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        return gateway;
    }

    private MessageWindowChatMemory memory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
    }

    @Test
    void candidateVariantKeepsStreamUsageAndTemperatureInSingleOptions() {
        ChatModel model = stubModel();
        WriterAgent agent = new WriterAgent(gateway(model), memory(), null);
        WriterContext context = new WriterContext();
        context.setChapterId(1L);
        context.setTitle("测试书");
        context.setUserInput("写第一章");
        context.setFrozenEvidence("冻结证据");

        BookModelUsage.Capture capture = new BookModelUsage.Capture();
        BookModelUsage.capture(capture, () -> agent.writeVariant(context, 2, chunk -> { }));

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        OpenAiChatOptions options = (OpenAiChatOptions) captor.getValue().getOptions();
        assertEquals(Boolean.TRUE, options.getStreamUsage(), "候选流式计量必须保留 streamUsage");
        assertEquals(0.9d, options.getTemperature(), "变体必须保留 temperature=0.9");
    }

    @Test
    void normalStreamingEnablesStreamUsageByDefault() {
        ChatModel model = stubModel();
        WriterAgent agent = new WriterAgent(gateway(model), memory(), null);
        WriterContext context = new WriterContext();
        context.setChapterId(2L);
        context.setTitle("测试书");
        context.setUserInput("写第二章");

        agent.write(context, chunk -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        OpenAiChatOptions options = (OpenAiChatOptions) captor.getValue().getOptions();
        assertEquals(Boolean.TRUE, options.getStreamUsage(), "常规流式写作默认必须开启 streamUsage");
        assertNull(options.getTemperature(), "常规稿不应强制覆盖 temperature");
    }

    @Test
    void normalVariantMergesStreamUsageAndTemperatureInSingleOptions() {
        ChatModel model = stubModel();
        WriterAgent agent = new WriterAgent(gateway(model), memory(), null);
        WriterContext context = new WriterContext();
        context.setChapterId(3L);
        context.setTitle("测试书");
        context.setUserInput("写第三章");

        agent.writeVariant(context, 2, chunk -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        OpenAiChatOptions options = (OpenAiChatOptions) captor.getValue().getOptions();
        assertEquals(Boolean.TRUE, options.getStreamUsage(), "变体稿默认必须合并 streamUsage");
        assertEquals(0.9d, options.getTemperature(), "变体稿必须保留 temperature=0.9");
    }

    @Test
    void normalStreamingOmitsStreamUsageWhenDisabled() {
        ChatModel model = stubModel();
        WriterAgent agent = new WriterAgent(gateway(model), memory(), null);
        agent.setStreamUsageEnabledForTest(false);
        WriterContext context = new WriterContext();
        context.setChapterId(4L);
        context.setTitle("测试书");
        context.setUserInput("写第四章");

        agent.write(context, chunk -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        assertNull(captor.getValue().getOptions(), "关闭 streamUsage 且非变体时不应附带 options");
    }

    @Test
    void isBlockTimeoutUsesTimeoutCauseNotMessageText() {
        assertTrue(WriterAgent.isBlockTimeout(new RuntimeException(new TimeoutException("x"))));
        assertFalse(WriterAgent.isBlockTimeout(
                new IllegalStateException("Timeout on blocking read for fake")),
                "仅凭异常消息文本不得判定为阻塞超时");
    }
}
