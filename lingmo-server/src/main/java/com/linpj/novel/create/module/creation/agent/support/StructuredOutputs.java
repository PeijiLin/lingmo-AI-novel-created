package com.linpj.novel.create.module.creation.agent.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;

/**
 * 结构化输出统一解析与可选 JSON_OBJECT 模式辅助类。
 *
 * <p>Spring AI 1.1.2 的 {@link BeanOutputConverter#convert(String)} 在空响应或非法 JSON 时
 * 抛出 {@link RuntimeException} 而非返回 {@code null}；本工具收敛两类既有契约：
 * {@link #parseOrThrow}（账本/规划等关键节点快失败）与 {@link #parseOrNull}（审查/策展等降级节点）。
 */
public final class StructuredOutputs {

    private static final Logger log = LoggerFactory.getLogger(StructuredOutputs.class);

    private StructuredOutputs() {
    }

    /** 解析结构化 JSON，空响应、非法 JSON 或空结果一律抛 {@link IllegalStateException}。 */
    public static <T> T parseOrThrow(BeanOutputConverter<T> converter, String rawText, String scene) {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalStateException(scene + "模型返回空响应");
        }
        T result;
        try {
            result = converter.convert(rawText);
        } catch (RuntimeException e) {
            log.warn("{}响应解析失败: {}", scene, e.getMessage());
            throw new IllegalStateException(scene + "响应解析失败: " + e.getMessage(), e);
        }
        if (result == null) {
            throw new IllegalStateException(scene + "响应解析失败：结果为空");
        }
        return result;
    }

    /** 解析结构化 JSON，空响应或解析异常记录告警并返回 {@code null}，供降级策略接管。 */
    public static <T> T parseOrNull(BeanOutputConverter<T> converter, String rawText, String scene) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        try {
            return converter.convert(rawText);
        } catch (RuntimeException e) {
            log.warn("{}响应解析失败，按降级策略处理: {}", scene, e.getMessage());
            return null;
        }
    }

    /** 开启时向请求附加 OpenAI 兼容 {@code response_format: json_object}；关闭时不触碰 options。 */
    public static void applyJsonObjectModeIfEnabled(ChatClient.ChatClientRequestSpec spec, boolean enabled) {
        if (!enabled || spec == null) {
            return;
        }
        spec.options(OpenAiChatOptions.builder()
                .responseFormat(ResponseFormat.builder().type(ResponseFormat.Type.JSON_OBJECT).build())
                .build());
    }
}
