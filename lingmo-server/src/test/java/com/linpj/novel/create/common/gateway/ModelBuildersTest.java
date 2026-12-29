package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.config.BookChatModel;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;

import java.lang.reflect.Field;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * ModelBuilders 构建单测：两条通道都能离线构建并透传自定义读超时与 ObservationRegistry。
 */
class ModelBuildersTest {

    @Test
    void openAiDefaultBuilds() {
        assertNotNull(ModelBuilders.openAiDefault("http://localhost:1", "test-key", "test-model"));
    }

    @Test
    void singleAttemptBuilds() {
        assertNotNull(ModelBuilders.singleAttempt("http://localhost:1", "test-key", "test-model"));
    }

    @Test
    void openAiDefaultPropagatesReadTimeoutAndObservationRegistry() throws Exception {
        ObservationRegistry registry = ObservationRegistry.create();
        ChatModel model = ModelBuilders.openAiDefault(
                "http://localhost:1", "test-key", "test-model", Duration.ofSeconds(60), registry);

        assertSame(registry, fieldValue(model, "observationRegistry"));
        assertReadTimeout(model, Duration.ofSeconds(60));
    }

    @Test
    void singleAttemptPropagatesReadTimeoutAndObservationRegistry() throws Exception {
        ObservationRegistry registry = ObservationRegistry.create();
        ChatModel model = ModelBuilders.singleAttempt(
                "http://localhost:1", "test-key", "test-model", Duration.ofSeconds(120), registry);

        assertSame(registry, fieldValue(model, "observationRegistry"));
        assertReadTimeout(model, Duration.ofSeconds(120));
    }

    @Test
    void nullObservationRegistryFallsBackToNoop() throws Exception {
        ChatModel defaultModel = ModelBuilders.openAiDefault(
                "http://localhost:1", "test-key", "test-model", Duration.ofSeconds(60), null);
        ChatModel bookModel = BookChatModel.create(
                "http://localhost:1", "test-key", "test-model", Duration.ofSeconds(120), null);

        assertSame(ObservationRegistry.NOOP, fieldValue(defaultModel, "observationRegistry"));
        assertSame(ObservationRegistry.NOOP, fieldValue(bookModel, "observationRegistry"));
    }

    private static void assertReadTimeout(ChatModel chatModel, Duration expectedReadTimeout) throws Exception {
        assertInstanceOf(OpenAiChatModel.class, chatModel);
        OpenAiApi api = (OpenAiApi) fieldValue(chatModel, "openAiApi");

        Object restClient = fieldValue(api, "restClient");
        Object requestFactory = fieldValue(restClient, "clientRequestFactory");
        assertInstanceOf(JdkClientHttpRequestFactory.class, requestFactory);
        assertSame(LlmHttpClients.shared(), fieldValue(requestFactory, "httpClient"));
        assertEquals(expectedReadTimeout, fieldValue(requestFactory, "readTimeout"));

        Object webClient = fieldValue(api, "webClient");
        Object exchangeFunction = fieldValue(webClient, "exchangeFunction");
        Object connector = fieldValue(exchangeFunction, "connector");
        assertInstanceOf(JdkClientHttpConnector.class, connector);
        assertSame(LlmHttpClients.shared(), fieldValue(connector, "httpClient"));
        assertEquals(expectedReadTimeout, fieldValue(connector, "readTimeout"));
    }

    private static Object fieldValue(Object target, String fieldName) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(target.getClass().getName() + "." + fieldName);
    }
}