package com.linpj.novel.create.common.config;

import com.linpj.novel.create.NovelCreationPlatformApplication;
import com.linpj.novel.create.common.gateway.DefaultLlmGateway;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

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
            ctx.registerBean("novelDataSource", DataSource.class, () -> mock(DataSource.class));
            ctx.registerBean("embeddingModel", EmbeddingModel.class, () -> mock(EmbeddingModel.class));
            ctx.registerBean("openAiChatModel", ChatModel.class, () -> mock(ChatModel.class));
            ctx.registerBean("stringRedisTemplate", StringRedisTemplate.class, () -> mock(StringRedisTemplate.class));
            ctx.register(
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

            PgVectorStore pgVectorStore = ctx.getBean(PgVectorStore.class);
            assertEquals(Boolean.FALSE, ReflectionTestUtils.getField(pgVectorStore, "initializeSchema"),
                    "PgVectorStore initializeSchema 默认必须为 false");
            assertInstanceOf(MaxCountTokenBatchingStrategy.class,
                    ReflectionTestUtils.getField(pgVectorStore, "batchingStrategy"),
                    "PgVectorStore 必须保留 MaxCountTokenBatchingStrategy");

            assertNotNull(ctx.getBean(BookChatModel.class));
            BeanDefinition bookChatModelDef = ctx.getBeanDefinition("bookChatModel");
            assertEquals("llmModelConfig", bookChatModelDef.getFactoryBeanName(),
                    "BookChatModel bean 必须由 LlmModelConfig 提供");
            assertFalse(Arrays.stream(VectorStoreConfig.class.getDeclaredMethods())
                            .anyMatch(method -> "bookChatModel".equals(method.getName())),
                    "VectorStoreConfig 不得再声明 bookChatModel 方法");
        }
    }

    @Test
    void vectorStoreConfigHonorsInitializeSchemaOverride() {
        VectorStoreConfig config = new VectorStoreConfig();
        ReflectionTestUtils.setField(config, "embeddingDimensions", 1024);
        ReflectionTestUtils.setField(config, "embeddingMaxBatchSize", 10);
        ReflectionTestUtils.setField(config, "embeddingMaxBatchTokens", 6000);
        ReflectionTestUtils.setField(config, "initializeSchema", true);

        PgVectorStore store = config.pgVectorStore(mock(DataSource.class), mock(EmbeddingModel.class));

        assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(store, "initializeSchema"),
                "显式配置 novel.kb.vector-store.initialize-schema=true 时应透传给 PgVectorStore");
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
