package com.linpj.novel.create.common.config;

import com.linpj.novel.create.common.memory.LettuceRedisChatMemoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;

/**
 * Redis 对话记忆装配：默认使用 Lettuce 仓库与 StringRedisTemplate 共享连接池（DB 15），
 * 并保留历史键前缀与 7 天 TTL。
 */
class RedisMemoryConfigTest {

    @Test
    void beanCreatesLettuceRepositoryWithDefaultPrefixAndTtl() {
        RedisMemoryConfig config = new RedisMemoryConfig();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);

        ChatMemoryRepository repository = config.redisChatMemoryRepository(redis);

        LettuceRedisChatMemoryRepository lettuceRepository =
                assertInstanceOf(LettuceRedisChatMemoryRepository.class, repository);
        assertEquals("spring_ai_alibaba_chat_memory:", lettuceRepository.keyPrefix());
        assertEquals(Duration.ofDays(7), lettuceRepository.ttl());
    }

    @Test
    void beanHonorsConfiguredPrefixAndTtlDays() {
        RedisMemoryConfig config = new RedisMemoryConfig();
        ReflectionTestUtils.setField(config, "keyPrefix", "custom_memory:");
        ReflectionTestUtils.setField(config, "ttlDays", 14L);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);

        ChatMemoryRepository repository = config.redisChatMemoryRepository(redis);

        LettuceRedisChatMemoryRepository lettuceRepository =
                assertInstanceOf(LettuceRedisChatMemoryRepository.class, repository);
        assertEquals("custom_memory:", lettuceRepository.keyPrefix());
        assertEquals(Duration.ofDays(14), lettuceRepository.ttl());
    }
}
