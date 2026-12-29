package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.config.BookChatModel;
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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * LlmHttpClients 单测：验证全仓 LLM 模型构建共享单一 JDK HttpClient 并正确透传读写超时。
 */
class LlmHttpClientsTest {

    @Test
    void sharedReturnsSameHttpClientInstanceAcrossCalls() {
        HttpClient first = LlmHttpClients.shared();
        HttpClient second = LlmHttpClients.shared();

        assertSame(first, second);
        assertEquals(Optional.of(LlmHttpClients.DEFAULT_CONNECT_TIMEOUT), first.connectTimeout());
        assertEquals(Duration.ofSeconds(10), LlmHttpClients.DEFAULT_CONNECT_TIMEOUT);
        assertEquals(Duration.ofSeconds(90), LlmHttpClients.DEFAULT_PIPELINE_READ_TIMEOUT);
    }

    @Test
    void requestFactoryAndClientConnectorAllowNullReadTimeout() throws Exception {
        JdkClientHttpRequestFactory factory = LlmHttpClients.requestFactory(null);
        JdkClientHttpConnector connector = LlmHttpClients.clientConnector(null);

        assertSame(LlmHttpClients.shared(), fieldValue(factory, "httpClient"));
        assertSame(LlmHttpClients.shared(), fieldValue(connector, "httpClient"));
        assertNull(fieldValue(factory, "readTimeout"));
        assertNull(fieldValue(connector, "readTimeout"));
    }

    @Test
    void bookChatModelAndModelBuildersReuseSharedHttpClientWithConfiguredReadTimeouts() throws Exception {
        HttpClient shared = LlmHttpClients.shared();

        ChatModel firstBook = BookChatModel.create("http://localhost:1", "k1", "m1", Duration.ofSeconds(33));
        ChatModel secondBook = BookChatModel.create("http://localhost:1", "k2", "m2", Duration.ofSeconds(44));
        ChatModel pipeline = ModelBuilders.openAiDefault("http://localhost:1", "k3", "m3");

        assertSharedClientAndReadTimeout(firstBook, shared, Duration.ofSeconds(33));
        assertSharedClientAndReadTimeout(secondBook, shared, Duration.ofSeconds(44));
        assertSharedClientAndReadTimeout(pipeline, shared, LlmHttpClients.DEFAULT_PIPELINE_READ_TIMEOUT);
    }

    @Test
    void customConnectTimeoutCreatesDistinctSharedClientsPerValue() {
        HttpClient defaultClient = LlmHttpClients.shared();
        Duration custom17 = Duration.ofSeconds(17);
        Duration custom23 = Duration.ofSeconds(23);

        assertSame(defaultClient, LlmHttpClients.shared(null));
        assertSame(defaultClient, LlmHttpClients.shared(LlmHttpClients.DEFAULT_CONNECT_TIMEOUT));

        HttpClient client17A = LlmHttpClients.shared(custom17);
        HttpClient client17B = LlmHttpClients.shared(custom17);
        HttpClient client23 = LlmHttpClients.shared(custom23);

        assertSame(client17A, client17B);
        assertNotSame(defaultClient, client17A);
        assertNotSame(client17A, client23);
        assertEquals(Optional.of(custom17), client17A.connectTimeout());
        assertEquals(Optional.of(custom23), client23.connectTimeout());
    }

    private static void assertSharedClientAndReadTimeout(ChatModel chatModel,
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
