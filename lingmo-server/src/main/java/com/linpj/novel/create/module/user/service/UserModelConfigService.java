package com.linpj.novel.create.module.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import com.linpj.novel.create.module.user.config.UserModelCrypto;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.mapper.UserModelConfigMapper;
import com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest;
import com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest;
import com.linpj.novel.create.module.user.pojo.UserModelConfig;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.user.pojo.UserModelConfigVo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 用户自配大模型（按创作档位）的存取与快照服务。
 *
 * <p>安全纪律：API Key 只以密文落库、只以掩码出参；日志与异常信息不回显明文 Key；
 * 身份只来自登录态（控制器注入 userId），接口不接受客户端指定用户。
 */
@Service
public class UserModelConfigService {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(UserModelConfigService.class);

    /** 测试连接专用有界执行器（守护线程）：不占用 ForkJoin 公共池，避免阻塞调用耗尽全 JVM 并行度。 */
    private static final java.util.concurrent.ExecutorService TEST_EXECUTOR =
            java.util.concurrent.Executors.newFixedThreadPool(4, runnable -> {
                Thread thread = new Thread(runnable, "user-model-test");
                thread.setDaemon(true);
                return thread;
            });

    /** 同用户每分钟测试连接上限（防出站探测滥用；与并发信号量叠加）。 */
    private static final long TEST_LIMIT_PER_MINUTE = 10;

    /** 映射器 */
    private final UserModelConfigMapper mapper;
    /** 加密 */
    private final UserModelCrypto crypto;
    /** 校验器 */
    private final UserModelConfigValidator validator;
    /** 测试超时 */
    private final Duration testTimeout;
    /** Redis模板 */
    private final StringRedisTemplate redisTemplate;
    /** 按用户互斥测试连接：同用户同时在途上限 1，其余快速拒绝（防探测面与线程堆积）。 */
    private final java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.Semaphore> testPermits =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Autowired
    public UserModelConfigService(UserModelConfigMapper mapper, UserModelCrypto crypto,
                                  UserModelConfigValidator validator, StringRedisTemplate redisTemplate) {
        this(mapper, crypto, validator, Duration.ofSeconds(15), redisTemplate);
    }

    public UserModelConfigService(UserModelConfigMapper mapper, UserModelCrypto crypto,
                                  UserModelConfigValidator validator) {
        this(mapper, crypto, validator, Duration.ofSeconds(15), null);
    }

    public UserModelConfigService(UserModelConfigMapper mapper, UserModelCrypto crypto,
                                  UserModelConfigValidator validator, Duration testTimeout) {
        this(mapper, crypto, validator, testTimeout, null);
    }

    public UserModelConfigService(UserModelConfigMapper mapper, UserModelCrypto crypto,
                                  UserModelConfigValidator validator, Duration testTimeout,
                                  StringRedisTemplate redisTemplate) {
        this.mapper = mapper;
        this.crypto = crypto;
        this.validator = validator;
        this.testTimeout = testTimeout;
        this.redisTemplate = redisTemplate;
    }

    /** 测试连接结果：errorKind 取 AUTH/MODEL/BASE_URL/TIMEOUT/OTHER，成功时为 null。 */
    public record TestResult(boolean ok, long latencyMs, String errorKind, String message) {
    }

    /** 当前用户四档配置总览（恒返四行，未配标记 configured=false）。 */
    public List<UserModelConfigVo> listForUser(Long userId) {
        requireUser(userId);
        var rows = mapper.selectList(new LambdaQueryWrapper<UserModelConfig>()
                .eq(UserModelConfig::getUserId, userId));
        var byTier = new java.util.HashMap<String, UserModelConfig>();
        for (var row : rows) {
            byTier.put(row.getTier(), row);
        }
        var result = new ArrayList<UserModelConfigVo>(4);
        for (CreationMode mode : CreationMode.values()) {
            var row = byTier.get(mode.name());
            result.add(row == null ? UserModelConfigVo.unconfigured(mode.name()) : UserModelConfigVo.from(row));
        }
        return result;
    }

    /** 按档位保存（新建或更新）；apiKey 留空保持已存密文，version 每次自增。 */
    public UserModelConfigVo upsertForUser(Long userId, String tierText, UserModelConfigUpsertRequest req) {
        requireUser(userId);
        ThrowsUtils.throwIf(req == null, ErrorCode.PARAMS_ERROR, "请求不能为空");
        String tier = parseTier(tierText);
        var existing = find(userId, tier);
        boolean creating = existing == null;

        String encrypted;
        String masked;
        if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
            validator.validateApiKey(req.getApiKey());
            requireCryptoForWrite();
            encrypted = crypto.encrypt(req.getApiKey());
            masked = crypto.mask(req.getApiKey());
        } else if (!creating) {
            encrypted = existing.getApiKeyEncrypted();
            masked = existing.getApiKeyMasked();
        } else {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 不能为空");
        }

        String baseUrl;
        if (req.getBaseUrl() != null && !req.getBaseUrl().isBlank()) {
            baseUrl = validator.normalizeBaseUrl(req.getBaseUrl());
        } else if (!creating) {
            baseUrl = existing.getBaseUrl();
        } else {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址不能为空");
        }

        String model;
        if (req.getModel() != null && !req.getModel().isBlank()) {
            validator.validateModel(req.getModel());
            model = req.getModel().trim();
        } else if (!creating) {
            model = existing.getModel();
        } else {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名不能为空");
        }

        var row = creating ? new UserModelConfig() : existing;
        row.setUserId(userId);
        row.setTier(tier);
        row.setBaseUrl(baseUrl);
        row.setApiKeyEncrypted(encrypted);
        row.setApiKeyMasked(masked);
        row.setModel(model);
        row.setEnabled(req.getEnabled() != null ? req.getEnabled()
                : creating || existing.getEnabled() == null || existing.getEnabled());
        row.setVersion(creating || existing.getVersion() == null ? 1 : existing.getVersion() + 1);
        row.setUpdatedAt(new Date());
        if (creating) {
            row.setCreatedAt(new Date());
            mapper.insert(row);
        } else {
            mapper.updateById(row);
        }
        log.info("用户模型配置已保存: userId={}, tier={}, model={}", userId, tier, model);
        return UserModelConfigVo.from(row);
    }

    /** 删除某档位配置（删除后该档位回落平台默认模型）。 */
    public void deleteForUser(Long userId, String tierText) {
        requireUser(userId);
        String tier = parseTier(tierText);
        var existing = find(userId, tier);
        if (existing != null) {
            mapper.deleteById(existing.getId());
        }
    }

    /**
     * 提交时快照：该用户该档位有启用中的配置时返回带配置 ID/版本的引用，
     * 否则平台引用。userId 为 null（旧入口/后台链路）恒为平台引用。
     */
    public ModelRef snapshot(Long userId, CreationMode mode) {
        if (userId == null || mode == null) {
            return ModelRef.platform(userId, mode);
        }
        try {
            var row = find(userId, mode.name());
            if (row == null || !Boolean.TRUE.equals(row.getEnabled())) {
                return ModelRef.platform(userId, mode);
            }
            return new ModelRef(userId, mode, row.getId(), row.getVersion(), row.getModel());
        } catch (RuntimeException e) {
            // 配置表不可用绝不能拖死每次登录态创作提交——回落平台引用（观测能力不阻断主链路）
            log.warn("用户模型快照查询失败，回落平台模型: userId={}, mode={}, error={}",
                    userId, mode, e.getMessage());
            return ModelRef.platform(userId, mode);
        }
    }

    /** 按配置行解密 API Key（仅供运行时构建模型调用）；行不存在返回 null。 */
    public String resolveApiKey(Long configId) {
        if (configId == null) {
            return null;
        }
        var row = mapper.selectById(configId);
        if (row == null) {
            return null;
        }
        return crypto.decrypt(row.getApiKeyEncrypted());
    }

    /** 按配置行取整行（运行时构建 ChatModel 需要 baseUrl 与 model）。 */
    public UserModelConfig findById(Long configId) {
        return configId == null ? null : mapper.selectById(configId);
    }

    /** 同用户固定窗口限频（Redis，故障放行；无 Redis 的单测实例跳过）。 */
    private void assertTestRateLimit(Long userId) {
        if (userId == null || redisTemplate == null) {
            return;
        }
        try {
            String key = "model_test_rate:" + userId;
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, 1, TimeUnit.MINUTES);
            }
            if (count != null && count > TEST_LIMIT_PER_MINUTE) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "测试连接过于频繁，请稍后再试");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("测试连接限流计数失败（放行）: userId={}, error={}", userId, e.getMessage());
        }
    }

    /** 测试连接（字段可为未保存草稿，留空从已存档位配置补齐）；不落库。 */
    public TestResult testConnection(Long userId, UserModelConfigTestRequest req) {
        requireUser(userId);
        assertTestRateLimit(userId);
        ThrowsUtils.throwIf(req == null, ErrorCode.PARAMS_ERROR, "请求不能为空");
        CreationMode tierMode = req.getTier() == null || req.getTier().isBlank()
                ? null : CreationMode.fromValue(req.getTier());
        var saved = tierMode == null ? null : find(userId, tierMode.name());

        String baseUrl = req.getBaseUrl() != null && !req.getBaseUrl().isBlank()
                ? req.getBaseUrl()
                : saved != null ? saved.getBaseUrl() : null;
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "接口地址不能为空");
        }
        // 草稿与已存地址统一复检（已存地址也要过当前策略：DNS 漂移/管理员收紧后不追溯放行）
        baseUrl = validator.normalizeBaseUrl(baseUrl);
        String apiKey;
        if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
            validator.validateApiKey(req.getApiKey());
            apiKey = req.getApiKey();
        } else if (saved != null) {
            apiKey = crypto.decrypt(saved.getApiKeyEncrypted());
        } else {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 不能为空");
        }
        String model;
        if (req.getModel() != null && !req.getModel().isBlank()) {
            validator.validateModel(req.getModel());
            model = req.getModel().trim();
        } else if (saved != null) {
            model = saved.getModel();
        } else {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名不能为空");
        }

        var permit = testPermits.computeIfAbsent(userId,
                id -> new java.util.concurrent.Semaphore(1, true));
        if (!permit.tryAcquire()) {
            return new TestResult(false, 0, "OTHER", "已有一次测试连接进行中，请稍后再试");
        }
        long start = System.nanoTime();
        try {
            ChatModel chatModel = chatModelFor(baseUrl, apiKey, model);
            var future = CompletableFuture.supplyAsync(() -> chatModel.call(new Prompt("ping")), TEST_EXECUTOR);
            try {
                future.get(testTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                future.cancel(true);
                return new TestResult(false, testTimeout.toMillis(), "TIMEOUT",
                        "连接超时（" + testTimeout.toSeconds() + " 秒无响应），请检查接口地址与网络");
            }
            long latencyMs = (System.nanoTime() - start) / 1_000_000;
            return new TestResult(true, latencyMs, null, "连接成功");
        } catch (Exception e) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            String message = sanitize(cause.getMessage(), apiKey);
            return new TestResult(false, (System.nanoTime() - start) / 1_000_000,
                    classify(cause, message), message);
        } finally {
            permit.release();
        }
    }

    /** 测试连接用的临时模型（短超时、单次尝试）；子类单测可覆写。 */
    protected ChatModel chatModelFor(String baseUrl, String apiKey, String model) {
        return BookChatModel.create(baseUrl, apiKey, model, testTimeout);
    }

    /** 自配能力状态（DEF-03 前端预检）：加密 Key 是否配置、回环 baseUrl 是否放行。 */
    public record FeatureStatus(boolean selfConfigEnabled, boolean allowLoopback) {
    }

    /** feature状态 */
    public FeatureStatus featureStatus() {
        return new FeatureStatus(crypto.isConfigured(), validator.isLoopbackAllowed());
    }

    /** 查找 */
    private UserModelConfig find(Long userId, String tier) {
        return mapper.selectOne(new LambdaQueryWrapper<UserModelConfig>()
                .eq(UserModelConfig::getUserId, userId)
                .eq(UserModelConfig::getTier, tier));
    }

    /** 解析Tier */
    private String parseTier(String tierText) {
        try {
            return CreationMode.fromValue(tierText).name();
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "无效的档位: " + tierText);
        }
    }

    /** 确保用户 */
    private void requireUser(Long userId) {
        ThrowsUtils.throwIf(userId == null || userId <= 0, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
    }

    /** 确保加密写入 */
    private void requireCryptoForWrite() {
        if (!crypto.isConfigured()) {
            // DEF-03：归类为配置类错误（50001），不向用户暴露环境变量名（运维提示进日志）
            log.warn("用户自配模型保存被拒：服务端未配置 NOVEL_USER_MODEL_ENCRYPTION_KEY");
            throw new BusinessException(ErrorCode.OPERATION_ERROR,
                    "用户自配模型功能未启用，请联系管理员开启");
        }
    }

    /** classify */
    private String classify(Throwable cause, String message) {
        Integer httpStatus = httpStatusOf(cause);
        if (httpStatus != null && (httpStatus == 401 || httpStatus == 403)) {
            return "AUTH";
        }
        if (isTimeout(cause)) {
            return "TIMEOUT";
        }
        String lower = ((message == null ? "" : message) + " " + responseBodyOf(cause))
                .toLowerCase(Locale.ROOT)
                .trim();
        // HTTP 404 本身既可能是接口地址错误也可能是模型名不存在：结合响应消息区分
        if (httpStatus != null && httpStatus == 404) {
            return isModelNotFound(lower) ? "MODEL" : "BASE_URL";
        }
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "TIMEOUT";
        }
        if (lower.contains("401") || lower.contains("403") || lower.contains("unauthorized")
                || lower.contains("invalid api key") || lower.contains("authentication")
                || lower.contains("incorrect api key")) {
            return "AUTH";
        }
        if (isModelNotFound(lower)) {
            return "MODEL";
        }
        if (lower.contains("connect") || lower.contains("unknownhost") || lower.contains("connection")
                || lower.contains("404")) {
            return "BASE_URL";
        }
        return "OTHER";
    }

    /** 判断是否模型不Found */
    private static boolean isModelNotFound(String lowerMessage) {
        return lowerMessage.contains("model") && (lowerMessage.contains("not found")
                || lowerMessage.contains("does not exist")
                || lowerMessage.contains("invalid") || lowerMessage.contains("no such"));
    }

    /** 沿 cause 链提取 HTTP 响应体（模型不存在等细节常在响应体而非异常 message） */
    private static String responseBodyOf(Throwable cause) {
        Throwable current = cause;
        while (current != null) {
            if (current instanceof org.springframework.web.client.RestClientResponseException response) {
                return response.getResponseBodyAsString();
            }
            if (current instanceof org.springframework.web.client.HttpStatusCodeException response) {
                return response.getResponseBodyAsString();
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return "";
    }

    /** 沿 cause 链提取 HTTP 状态（Spring RestClient/HttpClientErrorException 等） */
    private static Integer httpStatusOf(Throwable cause) {
        Throwable current = cause;
        while (current != null) {
            if (current instanceof org.springframework.web.client.RestClientResponseException response) {
                return response.getStatusCode().value();
            }
            if (current instanceof org.springframework.web.client.HttpStatusCodeException response) {
                return response.getStatusCode().value();
            }
            Integer status = statusFromReflectiveMethod(current);
            if (status != null) {
                return status;
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return null;
    }

    /** 兼容 webflux/reactor-netty 等可选客户端异常（不强制引入编译期依赖） */
    private static Integer statusFromReflectiveMethod(Throwable current) {
        String className = current.getClass().getName();
        if (!className.contains("WebClientResponseException")
                && !className.contains("ResponseStatusException")) {
            return null;
        }
        try {
            java.lang.reflect.Method method = current.getClass().getMethod("getStatusCode");
            Object value = method.invoke(current);
            if (value instanceof org.springframework.http.HttpStatusCode statusCode) {
                return statusCode.value();
            }
            if (value instanceof Integer code) {
                return code;
            }
        } catch (ReflectiveOperationException ignored) {
            // 非预期客户端异常形态：退回按消息分类
        }
        return null;
    }

    /** 判断是否超时 */
    private static boolean isTimeout(Throwable cause) {
        Throwable current = cause;
        while (current != null) {
            if (current instanceof java.util.concurrent.TimeoutException
                    || current instanceof java.net.SocketTimeoutException) {
                return true;
            }
            String simpleName = current.getClass().getSimpleName();
            if (simpleName.contains("Timeout") && !(current instanceof org.springframework.web.client.ResourceAccessException)) {
                return true;
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return false;
    }

    /** 错误信息脱敏：抹掉明文 Key、抹掉完整 URL（DEF-04：不回显内部出站地址），并截断。 */
    private String sanitize(String message, String apiKey) {
        String text = message == null || message.isBlank() ? "未知错误" : message.trim();
        if (apiKey != null && !apiKey.isBlank()) {
            text = text.replace(apiKey, "***");
        }
        text = text.replaceAll("https?://\\S+", "[接口地址]");
        return text.length() > 200 ? text.substring(0, 200) : text;
    }
}
