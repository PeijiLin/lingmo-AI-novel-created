package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.config.BookChatModel;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;

/**
 * ChatModel 构建单点（工程化收敛 J-3）：收编全仓 OpenAiChatModel 构建，通道语义矩阵显式化：
 * <ul>
 *   <li>{@link #openAiDefault}：平台默认通道（PIPELINE / CRITIC / 异源 Critic 非候选）——Spring AI 默认 RetryTemplate，
 *       复用 {@link LlmHttpClients} 共享 HttpClient、可配读超时与 {@link ObservationRegistry}；</li>
 *   <li>{@link #singleAttempt}：单次尝试通道（BOOK_LEDGER / Critic 候选）——委托 {@link BookChatModel}
 *       （共享 JDK HttpClient、可配读超时、maxAttempts=1、保留上游状态/响应头与 {@link ObservationRegistry}）。</li>
 * </ul>
 *
 * <p>本类只负责「怎么建 ChatModel」；「建哪个通道/哪个模型」的选择语义
 * （UserModelResolver 用户自配解析、Critic 异源决策）留调用方。
 *
 * @author HL
 */
public final class ModelBuilders {

    private static final Duration DEFAULT_BOOK_LEDGER_READ_TIMEOUT = Duration.ofSeconds(120);

    private ModelBuilders() {
    }

    /** 平台默认通道：默认重试语义，统一绑定共享 HttpClient、默认 90s 读超时与 NOOP ObservationRegistry。 */
    public static ChatModel openAiDefault(String baseUrl, String apiKey, String model) {
        return openAiDefault(baseUrl, apiKey, model, LlmHttpClients.DEFAULT_PIPELINE_READ_TIMEOUT, ObservationRegistry.NOOP);
    }

    /** 平台默认通道：默认 10s 建连超时，支持自定义读超时与 ObservationRegistry（null registry 回落 NOOP）。 */
    public static ChatModel openAiDefault(String baseUrl, String apiKey, String model,
                                          Duration readTimeout, ObservationRegistry observationRegistry) {
        return openAiDefault(baseUrl, apiKey, model, LlmHttpClients.DEFAULT_CONNECT_TIMEOUT,
                readTimeout, observationRegistry);
    }

    /** 平台默认通道：支持自定义建连超时、读超时与 ObservationRegistry（null registry 回落 NOOP）。 */
    public static ChatModel openAiDefault(String baseUrl, String apiKey, String model,
                                          Duration connectTimeout, Duration readTimeout,
                                          ObservationRegistry observationRegistry) {
        ObservationRegistry registry = observationRegistry == null ? ObservationRegistry.NOOP : observationRegistry;
        Duration effectiveReadTimeout = readTimeout == null ? LlmHttpClients.DEFAULT_PIPELINE_READ_TIMEOUT : readTimeout;
        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .restClientBuilder(RestClient.builder()
                        .requestFactory(LlmHttpClients.requestFactory(connectTimeout, effectiveReadTimeout)))
                .webClientBuilder(WebClient.builder()
                        .clientConnector(LlmHttpClients.clientConnector(connectTimeout, effectiveReadTimeout)))
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model(model).build())
                .observationRegistry(registry)
                .build();
    }

    /** 单次尝试通道：整书账本/候选冻结语义（默认 120s 读超时与 NOOP ObservationRegistry）。 */
    public static ChatModel singleAttempt(String baseUrl, String apiKey, String model) {
        return singleAttempt(baseUrl, apiKey, model, DEFAULT_BOOK_LEDGER_READ_TIMEOUT, ObservationRegistry.NOOP);
    }

    /** 单次尝试通道：默认 10s 建连超时，支持自定义读超时与 ObservationRegistry（null registry 回落 NOOP）。 */
    public static ChatModel singleAttempt(String baseUrl, String apiKey, String model,
                                          Duration readTimeout, ObservationRegistry observationRegistry) {
        return singleAttempt(baseUrl, apiKey, model, LlmHttpClients.DEFAULT_CONNECT_TIMEOUT,
                readTimeout, observationRegistry);
    }

    /** 单次尝试通道：支持自定义建连超时、读超时与 ObservationRegistry（null registry 回落 NOOP）。 */
    public static ChatModel singleAttempt(String baseUrl, String apiKey, String model,
                                          Duration connectTimeout, Duration readTimeout,
                                          ObservationRegistry observationRegistry) {
        Duration effectiveReadTimeout = readTimeout == null ? DEFAULT_BOOK_LEDGER_READ_TIMEOUT : readTimeout;
        return BookChatModel.create(baseUrl, apiKey, model, connectTimeout, effectiveReadTimeout, observationRegistry);
    }
}