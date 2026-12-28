package com.linpj.novel.create.common.config;

import com.alibaba.cloud.ai.memory.redis.JedisRedisChatMemoryRepository;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;

/**
 * 对话记忆 Redis 仓库装配：与 Spring Data Redis 对齐 DB（spring.data.redis.database，默认 15），
 * 并在每次写入后为会话键设置 TTL，避免长期运行留下永不过期的记忆键。
 *
 * @author HL
 */
@Configuration
public class RedisMemoryConfig {

    /** 与 Alibaba memory-redis 默认前缀保持一致，兼容既有键布局 */
    static final String KEY_PREFIX = "spring_ai_alibaba_chat_memory:";

    /** 记忆键过期时间：窗口最多 10 条消息，7 天无写入即回收 */
    static final Duration MEMORY_TTL = Duration.ofDays(7);

    /** 主机 */
    @Value("${spring.data.redis.host}")
    private String host;
    /** 端口 */
    @Value("${spring.data.redis.port}")
    private int port;
    /** 密码 */
    @Value("${spring.data.redis.password:}")
    private String password;
    /** 数据库 */
    @Value("${spring.data.redis.database:15}")
    private int database;

    /** Redis对话记忆仓库 */
    @Bean("redisChatMemoryRepository")
    public ChatMemoryRepository redisChatMemoryRepository(StringRedisTemplate stringRedisTemplate) {
        JedisRedisChatMemoryRepository delegate = JedisRedisChatMemoryRepository.builder()
                .host(host)
                .port(port)
                .password(password)
                .database(database)
                .keyPrefix(KEY_PREFIX)
                .build();
        return new ExpiringChatMemoryRepository(delegate, stringRedisTemplate, KEY_PREFIX, MEMORY_TTL);
    }

    /**
     * 包装仓库：保存后对同一会话键设置过期时间。
     * 写入键由 Alibaba 仓库按 {@code keyPrefix + conversationId} 生成（Redis List）。
     */
    static final class ExpiringChatMemoryRepository implements ChatMemoryRepository {

        /** 委托 */
        private final ChatMemoryRepository delegate;
        /** Redis模板 */
        private final StringRedisTemplate redisTemplate;
        /** 键前缀 */
        private final String keyPrefix;
        /** TTL */
        private final Duration ttl;

        ExpiringChatMemoryRepository(ChatMemoryRepository delegate, StringRedisTemplate redisTemplate,
                                     String keyPrefix, Duration ttl) {
            this.delegate = delegate;
            this.redisTemplate = redisTemplate;
            this.keyPrefix = keyPrefix;
            this.ttl = ttl;
        }

        @Override
        public List<String> findConversationIds() {
            // 注意（1.1.2.0 sources 实证）：Alibaba 实现为 redisTemplate.keys(prefix+"*")（全库阻塞扫描）。
            // 当前业务无调用该接口，仅透传；若未来需要列举会话，应自建会话索引或改 SCAN，不要直接调它。
            return delegate.findConversationIds();
        }

        @Override
        public List<Message> findByConversationId(String conversationId) {
            return delegate.findByConversationId(conversationId);
        }

        @Override
        public void saveAll(String conversationId, List<Message> messages) {
            delegate.saveAll(conversationId, messages);
            redisTemplate.expire(keyPrefix + conversationId, ttl);
        }

        @Override
        public void deleteByConversationId(String conversationId) {
            delegate.deleteByConversationId(conversationId);
        }

        /** 键前缀测试 */
        String keyPrefixForTest() {
            return keyPrefix;
        }

        /** TTL测试 */
        Duration ttlForTest() {
            return ttl;
        }

        /** 委托测试 */
        ChatMemoryRepository delegateForTest() {
            return delegate;
        }
    }
}
