package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.common.config.properties.LlmHttpTimeoutProperties;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import com.linpj.novel.create.module.user.pojo.UserModelConfig;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import com.linpj.novel.create.module.user.service.UserModelConfigValidator;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 用户自配模型解析：按快照引用的配置行构建 ChatModel 并按 (配置行, 版本, 通道) 缓存。
 *
 * <p>语义（写死，不随缓存冷热漂移）：每次解析都先读当前配置行——行不存在（已删）、
 * 已禁用、归属/档位与引用不符、解密或构建失败、地址复检不通过时一律返回 null 由网关
 * 回落平台模型，绝不抛异常拖垮创作任务。配置在快照之后被修改时按当前行构建（旧版本
 * 的密文已被原地更新覆盖，历史版本无从重建）；缓存键取行版本，删配置时主动逐出该配置
 * 的全部缓存项，保证「删后立即回落」。
 *
 * <p>构建方式与平台通道同源：PIPELINE/CRITIC 复用 {@code LlmModelConfig} / {@link ModelBuilders} 的默认重试构建，
 * BOOK_LEDGER 复用 {@link BookChatModel#create} 的单次尝试语义（保留上游状态/响应头）。
 * baseUrl 每次构建前按当前策略复检（保存时的校验结果不随 DNS/策略变化自动失效）。
 */
@Component
public class UserModelResolver {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(UserModelResolver.class);
    /** MAXCACHEENTRIES */
    private static final int MAX_CACHE_ENTRIES = 256;

    /** 配置 */
    private final UserModelConfigService configs;
    /** 校验器 */
    private final UserModelConfigValidator validator;
    /** 通道超时配置 */
    private final LlmHttpTimeoutProperties timeoutProperties;
    /** 可观测注册表 */
    private final ObservationRegistry observationRegistry;
    /** 有界 access-order LRU 缓存：所有读写与逐出均在 cache 监视器下执行 */
    private final Map<String, ChatModel> cache;

    @Autowired
    public UserModelResolver(UserModelConfigService configs,
                             UserModelConfigValidator validator,
                             ObjectProvider<LlmHttpTimeoutProperties> timeoutPropertiesProvider,
                             ObjectProvider<ObservationRegistry> observationRegistryProvider) {
        this(configs, validator, MAX_CACHE_ENTRIES, timeoutPropertiesProvider, observationRegistryProvider);
    }

    /** 兼容构造（单测与历史装配）：默认超时与 NOOP ObservationRegistry。 */
    public UserModelResolver(UserModelConfigService configs, UserModelConfigValidator validator) {
        this(configs, validator, MAX_CACHE_ENTRIES, null, null);
    }

    UserModelResolver(UserModelConfigService configs, UserModelConfigValidator validator, int maxCacheEntries) {
        this(configs, validator, maxCacheEntries, null, null);
    }

    UserModelResolver(UserModelConfigService configs,
                      UserModelConfigValidator validator,
                      int maxCacheEntries,
                      ObjectProvider<LlmHttpTimeoutProperties> timeoutPropertiesProvider,
                      ObjectProvider<ObservationRegistry> observationRegistryProvider) {
        if (maxCacheEntries <= 0) {
            throw new IllegalArgumentException("maxCacheEntries 必须大于 0");
        }
        this.configs = configs;
        this.validator = validator;
        this.timeoutProperties = timeoutPropertiesProvider == null
                ? new LlmHttpTimeoutProperties()
                : timeoutPropertiesProvider.getIfUnique(LlmHttpTimeoutProperties::new);
        this.observationRegistry = observationRegistryProvider == null
                ? ObservationRegistry.NOOP
                : observationRegistryProvider.getIfUnique(() -> ObservationRegistry.NOOP);
        this.cache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, ChatModel> eldest) {
                return size() > maxCacheEntries;
            }
        };
    }

    /** 解析用户模型；平台引用/配置不可用时返回 null（调用方回落平台 Bean），永不抛异常。 */
    public ChatModel resolve(ModelTask task, ModelRef ref) {
        if (ref == null || ref.isPlatform()) {
            return null;
        }
        try {
            UserModelConfig row = configs.findById(ref.configId());
            if (row == null) {
                evictConfig(ref.configId());
                log.warn("用户模型配置行不存在，回落平台模型: configId={}, tier={}", ref.configId(), ref.mode());
                return null;
            }
            if (!rowMatches(row, ref)) {
                log.warn("用户模型配置行与引用不匹配（禁用/归属/档位），回落平台模型: configId={}", ref.configId());
                return null;
            }
            String key = cacheKey(row.getId(), row.getVersion(), task);
            ChatModel cached;
            synchronized (cache) {
                cached = cache.get(key);
            }
            if (cached != null) {
                return cached;
            }
            String baseUrl = validator.normalizeBaseUrl(row.getBaseUrl());
            String apiKey = configs.resolveApiKey(row.getId());
            if (apiKey == null) {
                log.warn("用户模型配置无可用 Key，回落平台模型: configId={}", ref.configId());
                return null;
            }
            ChatModel built = build(task, baseUrl, apiKey, row.getModel());
            synchronized (cache) {
                ChatModel existing = cache.get(key);
                if (existing != null) {
                    return existing;
                }
                cache.put(key, built);
                return built;
            }
        } catch (RuntimeException e) {
            log.warn("用户模型解析失败，回落平台模型: configId={}, error={}", ref.configId(), e.getMessage());
            return null;
        }
    }

    /** 行匹配 */
    private boolean rowMatches(UserModelConfig row, ModelRef ref) {
        if (!Boolean.TRUE.equals(row.getEnabled())) {
            return false;
        }
        if (ref.userId() != null && !ref.userId().equals(row.getUserId())) {
            return false;
        }
        return ref.mode() == null || ref.mode().name().equals(row.getTier());
    }

    /** 逐出指定配置的全部缓存项 */
    private void evictConfig(Long configId) {
        String prefix = configId + ":";
        synchronized (cache) {
            cache.keySet().removeIf(key -> key.startsWith(prefix));
        }
    }

    /** 构建 */
    private ChatModel build(ModelTask task, String baseUrl, String apiKey, String model) {
        // 构建单点收归 ModelBuilders：BOOK_LEDGER 单次尝试 120s，CRITIC 60s，PIPELINE 默认 90s（透传建连超时）
        return switch (task) {
            case BOOK_LEDGER -> ModelBuilders.singleAttempt(
                    baseUrl, apiKey, model, timeoutProperties.getConnectTimeout(),
                    timeoutProperties.getBookLedgerReadTimeout(), observationRegistry);
            case CRITIC -> ModelBuilders.openAiDefault(
                    baseUrl, apiKey, model, timeoutProperties.getConnectTimeout(),
                    timeoutProperties.getCriticReadTimeout(), observationRegistry);
            case PIPELINE -> ModelBuilders.openAiDefault(
                    baseUrl, apiKey, model, timeoutProperties.getConnectTimeout(),
                    timeoutProperties.getPipelineReadTimeout(), observationRegistry);
        };
    }

    /** 缓存键 */
    private String cacheKey(Long configId, Integer version, ModelTask task) {
        return configId + ":" + version + ":" + task.name();
    }
}
