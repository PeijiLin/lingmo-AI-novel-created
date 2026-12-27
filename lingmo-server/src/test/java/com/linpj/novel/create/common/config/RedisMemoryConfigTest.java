package com.linpj.novel.create.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redis 对话记忆装配：必须与 spring.data.redis.database（DB 15）对齐，且写入键设置过期清理。
 */
class RedisMemoryConfigTest {

    @Test
    void saveAllSetsTtlOnTheSameKeyTheRepositoryWrites() {
        ChatMemoryRepository delegate = mock(ChatMemoryRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        var repository = new RedisMemoryConfig.ExpiringChatMemoryRepository(
                delegate, redis, "spring_ai_alibaba_chat_memory:", Duration.ofDays(7));
        List<UserMessage> messages = List.of(new UserMessage("你好"));

        repository.saveAll("writer:42", List.copyOf(messages));

        verify(delegate).saveAll("writer:42", List.copyOf(messages));
        verify(redis).expire("spring_ai_alibaba_chat_memory:writer:42", Duration.ofDays(7));
    }

    @Test
    void delegatePassThroughForReadsAndDeletes() {
        ChatMemoryRepository delegate = mock(ChatMemoryRepository.class);
        when(delegate.findByConversationId("writer:1")).thenReturn(List.of());
        var repository = new RedisMemoryConfig.ExpiringChatMemoryRepository(
                delegate, mock(StringRedisTemplate.class), "p:", Duration.ofDays(1));

        assertNotNull(repository.findByConversationId("writer:1"));
        repository.deleteByConversationId("writer:1");

        verify(delegate).findByConversationId("writer:1");
        verify(delegate).deleteByConversationId("writer:1");
    }

    @Test
    void beanUsesSpringRedisDatabaseAndSamePrefixAsTtlWrapper() {
        RedisMemoryConfig config = new RedisMemoryConfig();
        ReflectionTestUtils.setField(config, "host", "127.0.0.1");
        ReflectionTestUtils.setField(config, "port", 6379);
        ReflectionTestUtils.setField(config, "password", "");
        ReflectionTestUtils.setField(config, "database", 15);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);

        ChatMemoryRepository repository = config.redisChatMemoryRepository(redis);

        RedisMemoryConfig.ExpiringChatMemoryRepository expiring =
                (RedisMemoryConfig.ExpiringChatMemoryRepository) repository;
        assertEquals("spring_ai_alibaba_chat_memory:", expiring.keyPrefixForTest());
        assertEquals(Duration.ofDays(7), expiring.ttlForTest());
        org.springframework.ai.chat.memory.ChatMemoryRepository delegate = expiring.delegateForTest();
        Object connectionFactory = ReflectionTestUtils.getField(delegate, "connectionFactory");
        org.springframework.data.redis.connection.jedis.JedisConnectionFactory jedis =
                (org.springframework.data.redis.connection.jedis.JedisConnectionFactory) connectionFactory;
        assertEquals(15, jedis.getStandaloneConfiguration().getDatabase(),
                "Alibaba Jedis 记忆仓库必须连到与 StringRedisTemplate 相同的 DB 15");
    }
}
