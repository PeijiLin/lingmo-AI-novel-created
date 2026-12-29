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
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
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

    @Test
    void sixArgOverloadsPropagateNonDefaultConnectTimeoutAndShareClientPerTimeout() throws Exception {
        ObservationRegistry registry = ObservationRegistry.create();
        Duration customConnect = Duration.ofSeconds(19);
        Duration otherConnect = Duration.ofSeconds(29);

        ChatModel defaultModel = ModelBuilders.openAiDefault(
                "http://localhost:1", "test-key", "test-model", customConnect, Duration.ofSeconds(65), registry);
        ChatModel singleAttemptModel = ModelBuilders.singleAttempt(
                "http://localhost:1", "test-key", "test-model", customConnect, Duration.ofSeconds(125), registry);
        ChatModel bookModel = BookChatModel.create(
                "http://localhost:1", "test-key", "test-model", otherConnect, Duration.ofSeconds(130), registry);

        HttpClient expected19 = LlmHttpClients.shared(customConnect);
        HttpClient expected29 = LlmHttpClients.shared(otherConnect);
        assertEquals(Optional.of(customConnect), expected19.connectTimeout());
        assertEquals(Optional.of(otherConnect), expected29.connectTimeout());
        assertNotSame(LlmHttpClients.shared(), expected19);
        assertNotSame(expected19, expected29);

        assertClientAndReadTimeout(defaultModel, expected19, Duration.ofSeconds(65));
        assertClientAndReadTimeout(singleAttemptModel, expected19, Duration.ofSeconds(125));
        assertClientAndReadTimeout(bookModel, expected29, Duration.ofSeconds(130));
        assertSame(registry, fieldValue(defaultModel, "observationRegistry"));
        assertSame(registry, fieldValue(singleAttemptModel, "observationRegistry"));
        assertSame(registry, fieldValue(bookModel, "observationRegistry"));
    }

    private static void assertReadTimeout(ChatModel chatModel, Duration expectedReadTimeout) throws Exception {
        assertClientAndReadTimeout(chatModel, LlmHttpClients.shared(), expectedReadTimeout);
    }

    private static void assertClientAndReadTimeout(ChatModel chatModel,
                                                   HttpClient expectedClient,
                                                   Duration expectedReadTimeout) throws Exception {
        assertInstanceOf(OpenAiChatModel.class, chatModel);
        OpenAiApi api = (OpenAiApi) fieldValue(chatModel, "openAiApi");

        Object restClient = fieldValue(api, "restClient");
        Object requestFactory = fieldValue(restClient, "clientRequestFactory");
        assertInstanceOf(JdkClientHttpRequestFactory.class, requestFactory);
        assertSame(expectedClient, fieldValue(requestFactory, "httpClient"));
        assertEquals(expectedReadTimeout, fieldValue(requestFactory, "readTimeout"));

        Object webClient = fieldValue(api, "webClient");
        Object exchangeFunction = fieldValue(webClient, "exchangeFunction");
        Object connector = fieldValue(exchangeFunction, "connector");
        assertInstanceOf(JdkClientHttpConnector.class, connector);
        assertSame(expectedClient, fieldValue(connector, "httpClient"));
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