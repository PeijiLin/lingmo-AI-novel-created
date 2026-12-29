package com.linpj.novel.create.common.memory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * LettuceRedisChatMemoryRepository 单元测试：原子 Lua 写入与过期、兼容旧 Alibaba JSON 格式、SCAN 遍历与删除。
 */
class LettuceRedisChatMemoryRepositoryTest {

    private static final String KEY_PREFIX = "spring_ai_alibaba_chat_memory:";
    private static final Duration TTL = Duration.ofDays(7);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void saveAllExecutesAtomicLuaScriptWithKeyPrefixAndTtlMillis() throws Exception {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        LettuceRedisChatMemoryRepository repository =
                new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, TTL);

        UserMessage userMessage = UserMessage.builder()
                .text("你好")
                .metadata(Map.of("source", "web"))
                .build();
        AssistantMessage assistantMessage = new AssistantMessage("你好呀");

        repository.saveAll("writer:42", List.of(userMessage, assistantMessage));

        ArgumentCaptor<RedisScript<Long>> scriptCaptor = ArgumentCaptor.forClass(RedisScript.class);
        ArgumentCaptor<Object> firstArgCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> secondArgCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> thirdArgCaptor = ArgumentCaptor.forClass(Object.class);

        verify(redisTemplate).execute(
                scriptCaptor.capture(),
                eq(List.of("spring_ai_alibaba_chat_memory:writer:42")),
                firstArgCaptor.capture(),
                secondArgCaptor.capture(),
                thirdArgCaptor.capture()
        );

        String scriptText = scriptCaptor.getValue().getScriptAsString();
        assertTrue(scriptText.contains("DEL"), "Lua 脚本应先删除旧列表");
        assertTrue(scriptText.contains("RPUSH"), "Lua 脚本应按顺序 RPUSH 写入消息");
        assertTrue(scriptText.contains("PEXPIRE"), "Lua 脚本应原子设置毫秒级过期时间");
        assertEquals(String.valueOf(TTL.toMillis()), firstArgCaptor.getValue());

        JsonNode userJson = OBJECT_MAPPER.readTree((String) secondArgCaptor.getValue());
        assertEquals("USER", userJson.get("messageType").asText());
        assertEquals("你好", userJson.get("text").asText());
        assertEquals("web", userJson.get("metadata").get("source").asText());

        JsonNode assistantJson = OBJECT_MAPPER.readTree((String) thirdArgCaptor.getValue());
        assertEquals("ASSISTANT", assistantJson.get("messageType").asText());
        assertEquals("你好呀", assistantJson.get("text").asText());
        assertTrue(assistantJson.has("metadata"));

        // 空列表仅传 ttlMillis，交由 Lua 删除旧键且不执行 RPUSH/PEXPIRE
        repository.saveAll("writer:42", List.of());
        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(List.of("spring_ai_alibaba_chat_memory:writer:42")),
                eq(String.valueOf(TTL.toMillis()))
        );

        // null 列表同样仅传 ttlMillis 清理键
        repository.saveAll("writer:43", null);
        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(List.of("spring_ai_alibaba_chat_memory:writer:43")),
                eq(String.valueOf(TTL.toMillis()))
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByConversationIdDeserializesCurrentAndLegacyAlibabaFormatsAndSkipsCorruptEntry() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.range("spring_ai_alibaba_chat_memory:writer:7", 0, -1)).thenReturn(List.of(
                "{\"messageType\":\"USER\",\"text\":\"你好\",\"metadata\":{}}",
                "{\"messageType\":\"ASSISTANT\",\"content\":\"旧回复\"}",
                "{\"role\":\"system\",\"content\":\"系统提示\"}",
                "{broken"
        ));

        LettuceRedisChatMemoryRepository repository =
                new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, TTL);

        List<Message> messages = repository.findByConversationId("writer:7");

        assertEquals(3, messages.size());
        assertInstanceOf(UserMessage.class, messages.get(0));
        assertEquals("你好", messages.get(0).getText());
        assertInstanceOf(AssistantMessage.class, messages.get(1));
        assertEquals("旧回复", messages.get(1).getText());
        assertInstanceOf(SystemMessage.class, messages.get(2));
        assertEquals("系统提示", messages.get(2).getText());
    }

    @Test
    @SuppressWarnings("unchecked")
    void findConversationIdsUsesScanNotKeys() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn(
                "spring_ai_alibaba_chat_memory:writer:1",
                "spring_ai_alibaba_chat_memory:writer:2"
        );
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        LettuceRedisChatMemoryRepository repository =
                new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, TTL);

        List<String> ids = repository.findConversationIds();

        assertEquals(List.of("writer:1", "writer:2"), ids);
        ArgumentCaptor<ScanOptions> optionsCaptor = ArgumentCaptor.forClass(ScanOptions.class);
        verify(redisTemplate).scan(optionsCaptor.capture());
        assertEquals("spring_ai_alibaba_chat_memory:*", optionsCaptor.getValue().getPattern());
        verify(cursor).close();
        verify(redisTemplate, never()).keys(anyString());
    }

    @Test
    void deleteByConversationIdDeletesPrefixedKey() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        LettuceRedisChatMemoryRepository repository =
                new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, TTL);

        repository.deleteByConversationId("writer:99");

        verify(redisTemplate).delete("spring_ai_alibaba_chat_memory:writer:99");
    }

    @Test
    void constructorValidatesArguments() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);

        assertThrows(IllegalArgumentException.class,
                () -> new LettuceRedisChatMemoryRepository(null, KEY_PREFIX, TTL));
        assertThrows(IllegalArgumentException.class,
                () -> new LettuceRedisChatMemoryRepository(redisTemplate, "  ", TTL));
        assertThrows(IllegalArgumentException.class,
                () -> new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, Duration.ofSeconds(-5)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByConversationIdSkipsUnknownTypeAndHandlesEmptyList() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.range("spring_ai_alibaba_chat_memory:empty", 0, -1)).thenReturn(List.of());
        when(listOps.range("spring_ai_alibaba_chat_memory:mixed", 0, -1)).thenReturn(Arrays.asList(
                "{\"messageType\":\"TOOL\",\"content\":\"工具输出\"}",
                "{\"messageType\":\"USER\",\"text\":\"保留\",\"metadata\":{\"k\":\"v\"}}",
                null,
                "[]"
        ));

        LettuceRedisChatMemoryRepository repository =
                new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, TTL);

        assertTrue(repository.findByConversationId("empty").isEmpty());
        List<Message> mixed = repository.findByConversationId("mixed");
        assertEquals(1, mixed.size());
        assertEquals("保留", mixed.get(0).getText());
        assertEquals("v", mixed.get(0).getMetadata().get("k"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByConversationIdRequiresTextualNonBlankFallbackAndRedactsParseErrorMessage() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.range("spring_ai_alibaba_chat_memory:fallback", 0, -1)).thenReturn(List.of(
                "{\"messageType\":123,\"role\":\"   \",\"type\":\"USER\",\"text\":{\"nested\":1},\"content\":\"   \",\"textContent\":\"回退正文\"}",
                "{\"messageType\":\"ASSISTANT\",\"text\":\"   \",\"content\":\"   \"}",
                "{\"secret\":\"敏感聊天片段_DO_NOT_LOG\""
        ));

        Logger logger = (Logger) LoggerFactory.getLogger(LettuceRedisChatMemoryRepository.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            LettuceRedisChatMemoryRepository repository =
                    new LettuceRedisChatMemoryRepository(redisTemplate, KEY_PREFIX, TTL);
            List<Message> messages = repository.findByConversationId("fallback");

            assertEquals(2, messages.size());
            assertInstanceOf(UserMessage.class, messages.get(0));
            assertEquals("回退正文", messages.get(0).getText());
            assertInstanceOf(AssistantMessage.class, messages.get(1));
            assertEquals("", messages.get(1).getText());

            assertTrue(appender.list.stream().anyMatch(event ->
                    event.getFormattedMessage().contains("JsonEOFException")
                            || event.getFormattedMessage().contains("JsonParseException")),
                    "解析失败日志应仅记录异常类名");
            assertTrue(appender.list.stream().noneMatch(event ->
                    event.getFormattedMessage().contains("敏感聊天片段_DO_NOT_LOG")),
                    "解析失败日志绝不得泄露原始聊天片段");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
