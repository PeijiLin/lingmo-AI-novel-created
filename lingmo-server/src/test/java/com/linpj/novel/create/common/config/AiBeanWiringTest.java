package com.linpj.novel.create.common.config;

import com.linpj.novel.create.NovelCreationPlatformApplication;
import com.linpj.novel.create.common.config.properties.LlmHttpTimeoutProperties;
import com.linpj.novel.create.common.gateway.CriticChatModel;
import com.linpj.novel.create.common.gateway.DefaultLlmGateway;
import com.linpj.novel.create.common.gateway.LlmHttpClients;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.boot.web.reactive.function.client.WebClientCustomizer;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AI 核心配置装配测试：验证关闭全局 Bean 覆盖后配置类可独立装配、
 * {@code BookChatModel} 与 {@code PgVectorStore} 职责分离且 {@code initializeSchema} 默认关闭。
 */
class AiBeanWiringTest {

    @Test
    void aiConfigurationsWireCleanlyWithoutBeanDefinitionOverriding() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.setAllowBeanDefinitionOverriding(false);
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("testProps", Map.of(
                    "spring.ai.openai.chat.api-key", "test-api-key",
                    "spring.ai.openai.chat.base-url", "http://localhost:1",
                    "spring.ai.openai.chat.options.model", "test-chat-model"
            )));
            ObservationRegistry observationRegistry = ObservationRegistry.create();
            ctx.registerBean("novelDataSource", DataSource.class, () -> mock(DataSource.class));
            ctx.registerBean("embeddingModel", EmbeddingModel.class, () -> mock(EmbeddingModel.class));
            ctx.registerBean("openAiChatModel", ChatModel.class, () -> mock(ChatModel.class));
            ctx.registerBean("stringRedisTemplate", StringRedisTemplate.class, () -> mock(StringRedisTemplate.class));
            ctx.registerBean("observationRegistry", ObservationRegistry.class, () -> observationRegistry);
            ctx.register(
                    LlmHttpTimeoutProperties.class,
                    VectorStoreConfig.class,
                    LlmModelConfig.class,
                    RedisMemoryConfig.class,
                    ChatClientConfig.class,
                    DefaultLlmGateway.class
            );

            ctx.refresh();

            Map<String, ChatClient> chatClients = ctx.getBeansOfType(ChatClient.class);
            assertEquals(1, chatClients.size(), "上下文中必须仅存在唯一 ChatClient bean");
            assertTrue(chatClients.containsKey("chatClientInit"), "唯一 ChatClient bean 必须为 chatClientInit");

            Map<String, ChatModel> chatModels = ctx.getBeansOfType(ChatModel.class);
            assertEquals(1, chatModels.size(), "上下文中必须仅存在唯一 ChatModel bean，避免按类型注入歧义");
            assertTrue(chatModels.containsKey("openAiChatModel"));

            VectorStore vectorStore = ctx.getBean(VectorStore.class);
            PgVectorStore pgVectorStore = assertInstanceOf(PgVectorStore.class, vectorStore,
                    "VectorStore bean 底层实例必须为 PgVectorStore");
            assertEquals(Boolean.FALSE, ReflectionTestUtils.getField(pgVectorStore, "initializeSchema"),
                    "PgVectorStore initializeSchema 默认必须为 false");
            assertInstanceOf(MaxCountTokenBatchingStrategy.class,
                    ReflectionTestUtils.getField(pgVectorStore, "batchingStrategy"),
                    "PgVectorStore 必须保留 MaxCountTokenBatchingStrategy");
            assertSame(observationRegistry, ReflectionTestUtils.getField(pgVectorStore, "observationRegistry"),
                    "PgVectorStore 必须接收注入的 ObservationRegistry");

            BookChatModel bookChatModel = ctx.getBean(BookChatModel.class);
            assertNotNull(bookChatModel);
            assertChatModelObservationAndTimeout(bookChatModel.model(), observationRegistry, Duration.ofSeconds(120));
            BeanDefinition bookChatModelDef = ctx.getBeanDefinition("bookChatModel");
            assertEquals("llmModelConfig", bookChatModelDef.getFactoryBeanName(),
                    "BookChatModel bean 必须由 LlmModelConfig 提供");

            CriticChatModel criticChatModel = ctx.getBean("criticDefaultChatModel", CriticChatModel.class);
            assertNotNull(criticChatModel);
            assertChatModelObservationAndTimeout(criticChatModel.model(), observationRegistry, Duration.ofSeconds(60));
            assertSame(criticChatModel.model(), ctx.getBean(DefaultLlmGateway.class).chatModel(ModelTask.CRITIC));

            RestClient.Builder restBuilder = RestClient.builder();
            ctx.getBean(RestClientCustomizer.class).customize(restBuilder);
            RestClient restClient = restBuilder.build();
            Object restFactory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
            assertInstanceOf(JdkClientHttpRequestFactory.class, restFactory);
            assertSame(LlmHttpClients.shared(), ReflectionTestUtils.getField(restFactory, "httpClient"));
            assertEquals(Duration.ofSeconds(90), ReflectionTestUtils.getField(restFactory, "readTimeout"));

            WebClient.Builder webBuilder = WebClient.builder();
            ctx.getBean(WebClientCustomizer.class).customize(webBuilder);
            WebClient webClient = webBuilder.build();
            Object exchangeFunction = ReflectionTestUtils.getField(webClient, "exchangeFunction");
            Object webConnector = ReflectionTestUtils.getField(exchangeFunction, "connector");
            assertInstanceOf(JdkClientHttpConnector.class, webConnector);
            assertSame(LlmHttpClients.shared(), ReflectionTestUtils.getField(webConnector, "httpClient"));
            assertEquals(Duration.ofSeconds(90), ReflectionTestUtils.getField(webConnector, "readTimeout"));

            assertFalse(Arrays.stream(VectorStoreConfig.class.getDeclaredMethods())
                            .anyMatch(method -> "bookChatModel".equals(method.getName())),
                    "VectorStoreConfig 不得再声明 bookChatModel 方法");
        }
    }

    private static void assertChatModelObservationAndTimeout(ChatModel model,
                                                             ObservationRegistry expectedRegistry,
                                                             Duration expectedReadTimeout) {
        assertInstanceOf(OpenAiChatModel.class, model);
        assertSame(expectedRegistry, ReflectionTestUtils.getField(model, "observationRegistry"));
        OpenAiApi api = (OpenAiApi) ReflectionTestUtils.getField(model, "openAiApi");
        Object restClient = ReflectionTestUtils.getField(api, "restClient");
        Object factory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
        assertInstanceOf(JdkClientHttpRequestFactory.class, factory);
        assertSame(LlmHttpClients.shared(), ReflectionTestUtils.getField(factory, "httpClient"));
        assertEquals(expectedReadTimeout, ReflectionTestUtils.getField(factory, "readTimeout"));
    }

    @Test
    void vectorStoreConfigHonorsInitializeSchemaOverrideViaPropertySource() throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.setAllowBeanDefinitionOverriding(false);
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("overrideProps", Map.of(
                    "novel.kb.vector-store.initialize-schema", "true"
            )));
            ctx.registerBean("novelDataSource", DataSource.class, () -> dataSource);
            ctx.registerBean("embeddingModel", EmbeddingModel.class, () -> mock(EmbeddingModel.class));
            ctx.register(VectorStoreConfig.class);

            ctx.refresh();

            VectorStore store = ctx.getBean(VectorStore.class);
            PgVectorStore pgStore = assertInstanceOf(PgVectorStore.class, store,
                    "VectorStoreConfig.pgVectorStore 返回的底层实例必须为 PgVectorStore");
            assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(pgStore, "initializeSchema"),
                    "通过 MapPropertySource 绑定 novel.kb.vector-store.initialize-schema=true 时应透传给 PgVectorStore");
            assertSame(ObservationRegistry.NOOP, ReflectionTestUtils.getField(pgStore, "observationRegistry"),
                    "未注入 ObservationRegistry 时应回落 NOOP");
        }
    }

    @Test
    void applicationYmlDoesNotEnableBeanDefinitionOverriding() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties props = yaml.getObject();

        assertNotNull(props);
        assertNull(props.getProperty("spring.main.allow-bean-definition-overriding"),
                "application.yml 不得再配置 spring.main.allow-bean-definition-overriding");
        assertEquals("false", props.getProperty("novel.kb.vector-store.initialize-schema"),
                "application.yml 应显式记录 novel.kb.vector-store.initialize-schema: false");
        assertEquals("10s", props.getProperty("novel.llm.http.connect-timeout"));
        assertEquals("90s", props.getProperty("novel.llm.http.pipeline-read-timeout"));
        assertEquals("120s", props.getProperty("novel.llm.http.book-ledger-read-timeout"));
        assertEquals("60s", props.getProperty("novel.llm.http.critic-read-timeout"));
    }

    @Test
    void applicationExcludesPgVectorStoreAutoConfiguration() {
        SpringBootApplication annotation =
                NovelCreationPlatformApplication.class.getAnnotation(SpringBootApplication.class);

        assertNotNull(annotation);
        assertTrue(Arrays.asList(annotation.exclude()).contains(PgVectorStoreAutoConfiguration.class),
                "NovelCreationPlatformApplication 必须排除 PgVectorStoreAutoConfiguration");
    }
}
