package com.linpj.novel.create.module.creation.agent.support;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link StructuredOutputs} 单元测试：统一结构化输出解析与可选 JSON_OBJECT 模式。
 */
class StructuredOutputsTest {

    record SamplePayload(String title, int count) {
    }

    private final BeanOutputConverter<SamplePayload> converter = new BeanOutputConverter<>(SamplePayload.class);

    @Test
    void parseOrThrowRejectsBlankResponse() {
        IllegalStateException nullEx = assertThrows(IllegalStateException.class,
                () -> StructuredOutputs.parseOrThrow(converter, null, "章节规划"));
        assertEquals("章节规划模型返回空响应", nullEx.getMessage());

        IllegalStateException blankEx = assertThrows(IllegalStateException.class,
                () -> StructuredOutputs.parseOrThrow(converter, "   \n ", "章节规划"));
        assertEquals("章节规划模型返回空响应", blankEx.getMessage());
    }

    @Test
    void parseOrThrowWrapsInvalidJson() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> StructuredOutputs.parseOrThrow(converter, "这不是 JSON", "章节规划"));
        assertTrue(ex.getMessage().startsWith("章节规划响应解析失败:"), ex.getMessage());
        assertNotNull(ex.getCause());
    }

    @Test
    void parseOrThrowParsesValidJson() {
        SamplePayload payload = StructuredOutputs.parseOrThrow(
                converter, "{\"title\":\"风起\",\"count\":3}", "章节规划");
        assertEquals("风起", payload.title());
        assertEquals(3, payload.count());
    }

    @Test
    @SuppressWarnings("unchecked")
    void parseOrThrowRejectsNullConverterResult() {
        BeanOutputConverter<SamplePayload> nullReturning = mock(BeanOutputConverter.class);
        when(nullReturning.convert(any(String.class))).thenReturn(null);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> StructuredOutputs.parseOrThrow(nullReturning, "{}", "章节规划"));
        assertEquals("章节规划响应解析失败：结果为空", ex.getMessage());
    }

    @Test
    void parseOrNullReturnsNullOnBlankOrInvalidJson() {
        assertNull(StructuredOutputs.parseOrNull(converter, null, "Critic 审查"));
        assertNull(StructuredOutputs.parseOrNull(converter, "  ", "Critic 审查"));
        assertNull(StructuredOutputs.parseOrNull(converter, "not json", "Critic 审查"));
    }

    @Test
    void parseOrNullParsesValidJson() {
        SamplePayload payload = StructuredOutputs.parseOrNull(
                converter, "{\"title\":\"雪落\",\"count\":5}", "Critic 审查");
        assertNotNull(payload);
        assertEquals("雪落", payload.title());
        assertEquals(5, payload.count());
    }

    @Test
    void applyJsonObjectModeIfEnabledSetsResponseFormatWhenEnabled() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);

        StructuredOutputs.applyJsonObjectModeIfEnabled(spec, true);

        ArgumentCaptor<ChatOptions> captor = ArgumentCaptor.forClass(ChatOptions.class);
        verify(spec).options(captor.capture());
        OpenAiChatOptions options = (OpenAiChatOptions) captor.getValue();
        assertNotNull(options.getResponseFormat());
        assertEquals(ResponseFormat.Type.JSON_OBJECT, options.getResponseFormat().getType());
    }

    @Test
    void applyJsonObjectModeIfEnabledSkipsOptionsWhenDisabled() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);

        StructuredOutputs.applyJsonObjectModeIfEnabled(spec, false);

        verify(spec, never()).options(any(ChatOptions.class));
    }
}
