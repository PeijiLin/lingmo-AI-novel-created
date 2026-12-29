package com.linpj.novel.create.common.config;

import com.linpj.novel.create.common.memory.LettuceRedisChatMemoryRepository;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * 对话记忆 Redis 仓库装配：复用 Spring Data Redis 的 Lettuce 连接池与数据库索引
 * （{@code spring.data.redis.database}，默认 15），并在原子 Lua 写入时设置 TTL。
 *
 * @author HL
 */
@Configuration
public class RedisMemoryConfig {

    /** 与历史 Alibaba memory-redis 默认前缀保持一致，确保滚动升级期间无缝读取既有键 */
    static final String DEFAULT_KEY_PREFIX = "spring_ai_alibaba_chat_memory:";

    /** 记忆键默认过期天数：窗口最多 10 条消息，7 天无写入即回收 */
    static final long DEFAULT_TTL_DAYS = 7L;

    /** 会话键前缀 */
    @Value("${novel.pipeline.memory.key-prefix:spring_ai_alibaba_chat_memory:}")
    private String keyPrefix = DEFAULT_KEY_PREFIX;

    /** 会话键过期天数 */
    @Value("${novel.pipeline.memory.ttl-days:7}")
    private long ttlDays = DEFAULT_TTL_DAYS;

    /** Redis 对话记忆仓库 */
    @Bean("redisChatMemoryRepository")
    public ChatMemoryRepository redisChatMemoryRepository(StringRedisTemplate stringRedisTemplate) {
        return new LettuceRedisChatMemoryRepository(stringRedisTemplate, keyPrefix, Duration.ofDays(ttlDays));
    }
}
