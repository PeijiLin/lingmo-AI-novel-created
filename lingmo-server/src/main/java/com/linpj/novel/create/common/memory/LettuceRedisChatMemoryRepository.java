package com.linpj.novel.create.common.memory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.util.Assert;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 基于 Lettuce（Spring Data Redis {@link StringRedisTemplate}）的对话记忆仓库。
 * <p>
 * 替代 spring-ai-alibaba 的 JedisRedisChatMemoryRepository：
 * <ul>
 *     <li>复用 Spring Data Redis 连接池与数据库索引（默认 DB 15），不再维护独立的 Jedis 连接池；</li>
 *     <li>通过原子 Lua 脚本完成 DEL + RPUSH + PEXPIRE，消除写入与过期时间之间的竞态窗口；</li>
 *     <li>反序列化同时兼容新格式（text/messageType）与历史 Alibaba 格式（content/role、大小写不敏感），
 *     损坏或未知类型条目记录警告并跳过，避免单条脏数据导致整段对话不可用；</li>
 *     <li>会话枚举使用 SCAN 游标而非阻塞式的 KEYS 命令。</li>
 * </ul>
 */
@Slf4j
public class LettuceRedisChatMemoryRepository implements ChatMemoryRepository {

    private static final String SAVE_ALL_LUA =
            "redis.call('DEL', KEYS[1]); if #ARGV > 1 then for i = 2, #ARGV do redis.call('RPUSH', KEYS[1], ARGV[i]) end; redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1])) end; return 1";

    private static final DefaultRedisScript<Long> SAVE_ALL_SCRIPT =
            new DefaultRedisScript<>(SAVE_ALL_LUA, Long.class);

    private static final int SCAN_BATCH_COUNT = 200;

    private static final TypeReference<Map<String, Object>> METADATA_TYPE_REF = new TypeReference<>() {
    };

    private final StringRedisTemplate redisTemplate;
    private final String keyPrefix;
    private final Duration ttl;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 构造 Lettuce 对话记忆仓库。
     *
     * @param redisTemplate Spring Data Redis 字符串模板（共享 Lettuce 连接池与 DB 配置）
     * @param keyPrefix     会话键前缀，需与历史键布局保持一致
     * @param ttl           会话键过期时长，必须为正数且至少 1 毫秒
     */
    public LettuceRedisChatMemoryRepository(StringRedisTemplate redisTemplate, String keyPrefix, Duration ttl) {
        Assert.notNull(redisTemplate, "redisTemplate 不能为空");
        Assert.hasText(keyPrefix, "keyPrefix 不能为空");
        Assert.isTrue(ttl != null && !ttl.isZero() && !ttl.isNegative() && ttl.toMillis() > 0,
                "ttl 必须为正数且至少 1 毫秒");
        this.redisTemplate = redisTemplate;
        this.keyPrefix = keyPrefix;
        this.ttl = ttl;
    }

    /**
     * 使用 SCAN 游标枚举当前前缀下的全部会话 ID，避免使用阻塞式 KEYS。
     */
    @Override
    public List<String> findConversationIds() {
        ScanOptions options = ScanOptions.scanOptions()
                .match(keyPrefix + "*")
                .count(SCAN_BATCH_COUNT)
                .build();
        // Redis SCAN 可能跨批次重复返回同一键，用 LinkedHashSet 保序去重
        Set<String> conversationIds = new LinkedHashSet<>();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            if (cursor == null) {
                return List.of();
            }
            while (cursor.hasNext()) {
                String key = cursor.next();
                if (key != null && key.startsWith(keyPrefix)) {
                    conversationIds.add(key.substring(keyPrefix.length()));
                }
            }
        }
        return new ArrayList<>(conversationIds);
    }

    /**
     * 读取会话消息列表；兼容历史 Alibaba JSON 字段，单条损坏或未知类型条目记录告警并跳过。
     */
    @Override
    public List<Message> findByConversationId(String conversationId) {
        Assert.hasText(conversationId, "conversationId 不能为空");
        List<String> rawEntries = redisTemplate.opsForList().range(keyPrefix + conversationId, 0, -1);
        if (rawEntries == null || rawEntries.isEmpty()) {
            return List.of();
        }
        List<Message> messages = new ArrayList<>(rawEntries.size());
        for (int i = 0; i < rawEntries.size(); i++) {
            Message message = deserializeMessage(conversationId, i, rawEntries.get(i));
            if (message != null) {
                messages.add(message);
            }
        }
        return messages;
    }

    /**
     * 通过原子 Lua 脚本覆盖写入会话消息并刷新 TTL；当消息为空或 null 时仅删除旧键。
     */
    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        Assert.hasText(conversationId, "conversationId 不能为空");
        String key = keyPrefix + conversationId;
        List<Object> args = new ArrayList<>();
        args.add(String.valueOf(ttl.toMillis()));
        if (messages != null && !messages.isEmpty()) {
            Assert.noNullElements(messages, "messages 不能包含 null 元素");
            for (Message message : messages) {
                args.add(serializeMessage(message));
            }
        }
        redisTemplate.execute(SAVE_ALL_SCRIPT, List.of(key), args.toArray(Object[]::new));
    }

    /**
     * 删除指定会话的记忆键。
     */
    @Override
    public void deleteByConversationId(String conversationId) {
        Assert.hasText(conversationId, "conversationId 不能为空");
        redisTemplate.delete(keyPrefix + conversationId);
    }

    /**
     * 返回当前会话键前缀，供测试与诊断使用。
     */
    public String keyPrefix() {
        return keyPrefix;
    }

    /**
     * 返回当前记忆键过期时长，供测试与诊断使用。
     */
    public Duration ttl() {
        return ttl;
    }

    private String serializeMessage(Message message) {
        MessageType messageType = message.getMessageType();
        Assert.notNull(messageType, "message.messageType 不能为空");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("messageType", messageType.name());
        payload.put("text", message.getText() == null ? "" : message.getText());
        Map<String, Object> metadata = message.getMetadata();
        if (metadata != null) {
            payload.put("metadata", metadata);
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化对话记忆消息失败", e);
        }
    }

    private Message deserializeMessage(String conversationId, int index, String raw) {
        if (raw == null || raw.isBlank()) {
            log.warn("跳过空对话记忆条目: conversationId={}, index={}", conversationId, index);
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (node == null || !node.isObject()) {
                log.warn("跳过非对象对话记忆条目: conversationId={}, index={}", conversationId, index);
                return null;
            }
            String rawType = readFirstText(node, "messageType", "role", "type");
            if (rawType == null || rawType.isBlank()) {
                log.warn("跳过缺少消息类型的对话记忆条目: conversationId={}, index={}", conversationId, index);
                return null;
            }
            String text = readFirstText(node, "text", "content", "textContent");
            Map<String, Object> metadata = readMetadata(node);
            String normalizedType = rawType.trim().toUpperCase(Locale.ROOT);
            return buildMessage(conversationId, index, normalizedType, text == null ? "" : text, metadata);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // 仅记录异常类名而非 e.getMessage()，防止解析报错文本带出聊天正文片段
            log.warn("跳过损坏的对话记忆条目: conversationId={}, index={}, reason={}",
                    conversationId, index, e.getClass().getSimpleName());
            return null;
        }
    }

    private String readFirstText(JsonNode node, String... fieldNames) {
        for (String fieldName : fieldNames) {
            JsonNode field = node.get(fieldName);
            if (field != null && field.isTextual()) {
                String value = field.asText();
                if (!value.isBlank()) {
                    return value;
                }
            }
        }
        return null;
    }

    private Map<String, Object> readMetadata(JsonNode node) {
        JsonNode metadataNode = node.get("metadata");
        if (metadataNode == null || !metadataNode.isObject() || metadataNode.isEmpty()) {
            return Collections.emptyMap();
        }
        return objectMapper.convertValue(metadataNode, METADATA_TYPE_REF);
    }

    private Message buildMessage(String conversationId, int index, String normalizedType,
                                 String text, Map<String, Object> metadata) {
        return switch (normalizedType) {
            case "USER" -> UserMessage.builder().text(text).metadata(metadata).build();
            case "ASSISTANT" -> AssistantMessage.builder().content(text).properties(metadata).build();
            case "SYSTEM" -> SystemMessage.builder().text(text).metadata(metadata).build();
            default -> {
                log.warn("跳过不支持的对话记忆消息类型: conversationId={}, index={}, messageType={}",
                        conversationId, index, normalizedType);
                yield null;
            }
        };
    }
}
