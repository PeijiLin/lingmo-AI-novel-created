package com.linpj.novel.create.module.user.service;

import com.linpj.novel.create.module.user.config.UserModelCrypto;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.mapper.UserModelConfigMapper;
import com.linpj.novel.create.module.user.pojo.UserModelConfig;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserModelConfigServiceTest {

    private UserModelConfigMapper mapper;
    private UserModelCrypto crypto;
    private UserModelConfigValidator validator;
    private UserModelConfigService service;

    private static String key32() {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (i + 7);
        }
        return Base64.getEncoder().encodeToString(key);
    }

    @BeforeEach
    void setUp() {
        mapper = mock(UserModelConfigMapper.class);
        crypto = new UserModelCrypto(key32());
        validator = new UserModelConfigValidator(false);
        service = new UserModelConfigService(mapper, crypto, validator);
    }

    private UserModelConfig row(long userId, String tier, String versionModel) {
        var row = new UserModelConfig();
        row.setId(11L);
        row.setUserId(userId);
        row.setTier(tier);
        row.setBaseUrl("https://8.8.8.8/v1");
        row.setApiKeyEncrypted(crypto.encrypt("sk-saved-secret-9999"));
        row.setApiKeyMasked(crypto.mask("sk-saved-secret-9999"));
        row.setModel(versionModel);
        row.setEnabled(true);
        row.setVersion(3);
        return row;
    }

    @Test
    void listReturnsFourTiersUnconfiguredWhenNoRows() {
        when(mapper.selectList(any())).thenReturn(List.of());
        var list = service.listForUser(7L);
        assertEquals(4, list.size());
        assertTrue(list.stream().noneMatch(v -> v.isConfigured()));
        assertEquals(List.of("FAST", "STANDARD", "REFINED", "PRECISE"),
                list.stream().map(v -> v.getTier()).toList());
    }

    @Test
    void upsertCreatesEncryptedRowWithMaskAndVersion1() {
        when(mapper.selectOne(any())).thenReturn(null);
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest();
        req.setBaseUrl("https://8.8.8.8/v1/");
        req.setApiKey("sk-brand-new-key-7777");
        req.setModel("deepseek-v3.2");

        var vo = service.upsertForUser(7L, "fast", req);

        var captor = ArgumentCaptor.forClass(UserModelConfig.class);
        verify(mapper).insert(captor.capture());
        var saved = captor.getValue();
        assertEquals("FAST", saved.getTier());
        assertEquals("https://8.8.8.8/v1", saved.getBaseUrl());
        assertNotEquals("sk-brand-new-key-7777", saved.getApiKeyEncrypted());
        assertEquals("sk-brand-new-key-7777", crypto.decrypt(saved.getApiKeyEncrypted()));
        assertEquals("••••7777", saved.getApiKeyMasked());
        assertEquals(1, saved.getVersion());
        assertTrue(vo.isConfigured());
        assertEquals("deepseek-v3.2", vo.getModel());
    }

    @Test
    void upsertBlankApiKeyKeepsCipherAndBumpsVersion() {
        var existing = row(7L, "PRECISE", "old-model");
        when(mapper.selectOne(any())).thenReturn(existing);
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest();
        req.setBaseUrl("https://8.8.8.8/v2");
        req.setApiKey("");
        req.setModel("new-model");

        service.upsertForUser(7L, "PRECISE", req);

        var captor = ArgumentCaptor.forClass(UserModelConfig.class);
        verify(mapper).updateById(captor.capture());
        var saved = captor.getValue();
        assertEquals(existing.getApiKeyEncrypted(), saved.getApiKeyEncrypted());
        assertEquals(4, saved.getVersion());
        assertEquals("new-model", saved.getModel());
    }

    @Test
    void upsertRejectsInvalidTierAndUnsafeBaseUrl() {
        when(mapper.selectOne(any())).thenReturn(null);
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest();
        req.setBaseUrl("http://169.254.169.254/latest");
        req.setApiKey("sk-x");
        req.setModel("m1");
        assertThrows(BusinessException.class, () -> service.upsertForUser(7L, "TURBO", req));
        assertThrows(BusinessException.class, () -> service.upsertForUser(7L, "FAST", req));
    }

    @Test
    void upsertWithoutApiKeyAndWithoutExistingRowFails() {
        when(mapper.selectOne(any())).thenReturn(null);
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setModel("m1");
        assertThrows(BusinessException.class, () -> service.upsertForUser(7L, "FAST", req));
    }

    @Test
    void deleteRemovesOnlyOwnTierRow() {
        when(mapper.selectOne(any())).thenReturn(row(7L, "FAST", "m1"));
        service.deleteForUser(7L, "FAST");
        verify(mapper).deleteById(11L);
    }

    @Test
    void snapshotHitsEnabledConfigAndMissesToPlatform() {
        when(mapper.selectOne(any())).thenReturn(row(7L, "REFINED", "qwen-max"));
        ModelRef hit = service.snapshot(7L, CreationMode.REFINED);
        assertFalse(hit.isPlatform());
        assertEquals(11L, hit.configId());
        assertEquals(3, hit.configVersion());
        assertEquals("qwen-max", hit.modelName());

        var disabled = row(7L, "REFINED", "qwen-max");
        disabled.setEnabled(false);
        when(mapper.selectOne(any())).thenReturn(disabled);
        ModelRef miss = service.snapshot(7L, CreationMode.REFINED);
        assertTrue(miss.isPlatform());

        when(mapper.selectOne(any())).thenReturn(null);
        assertTrue(service.snapshot(7L, CreationMode.FAST).isPlatform());
        assertTrue(service.snapshot(null, CreationMode.FAST).isPlatform());
    }

    @Test
    void resolveApiKeyDecryptsByConfigId() {
        var existing = row(7L, "FAST", "m1");
        when(mapper.selectById(11L)).thenReturn(existing);
        assertEquals("sk-saved-secret-9999", service.resolveApiKey(11L));
        when(mapper.selectById(99L)).thenReturn(null);
        assertNull(service.resolveApiKey(99L));
    }

    @Test
    void snapshotMapperFailureReturnsPlatformInsteadOfThrowing() {
        when(mapper.selectOne(any())).thenThrow(new RuntimeException("db down"));
        var ref = service.snapshot(7L, CreationMode.FAST);
        assertTrue(ref.isPlatform(), "查库失败不得拖垮每次创作提交");
        assertEquals(7L, ref.userId());
    }

    @Test
    void testConnectionRevalidatesSavedBaseUrlAgainstCurrentPolicy() {
        var saved = row(7L, "FAST", "saved-model");
        saved.setBaseUrl("https://192.168.1.10/v1"); // 存入后管理员收紧策略/DNS 漂移的模拟
        when(mapper.selectOne(any())).thenReturn(saved);
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setTier("FAST");
        assertThrows(BusinessException.class, () -> service.testConnection(7L, req),
                "已存地址在测试时必须按当前策略复检，不得原样直连");
    }

    /** 可测子类：覆写真实建模为桩 ChatModel，同时记录入参。 */
    private static class TestableService extends UserModelConfigService {
        ChatModel stub;
        String seenBaseUrl;
        String seenApiKey;
        String seenModel;

        TestableService(UserModelConfigMapper mapper, UserModelCrypto crypto, UserModelConfigValidator validator) {
            super(mapper, crypto, validator);
        }

        TestableService(UserModelConfigMapper mapper, UserModelCrypto crypto, UserModelConfigValidator validator,
                        java.time.Duration testTimeout) {
            super(mapper, crypto, validator, testTimeout);
        }

        TestableService(UserModelConfigMapper mapper, UserModelCrypto crypto, UserModelConfigValidator validator,
                        java.time.Duration testTimeout, org.springframework.data.redis.core.StringRedisTemplate redis) {
            super(mapper, crypto, validator, testTimeout, redis);
        }

        @Override
        protected ChatModel chatModelFor(String baseUrl, String apiKey, String model) {
            seenBaseUrl = baseUrl;
            seenApiKey = apiKey;
            seenModel = model;
            return stub;
        }
    }

    @Test
    void testConnectionSucceedsWithStubModel() {
        var testable = new TestableService(mapper, crypto, validator);
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenReturn(mock(ChatResponse.class));
        testable.stub = model;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft-key");
        req.setModel("m-draft");
        var result = testable.testConnection(7L, req);
        assertTrue(result.ok(), () -> "应成功: " + result.message());
        assertEquals("sk-draft-key", testable.seenApiKey);
    }

    @Test
    void testConnectionSecondConcurrentCallForSameUserReturnsBusy() throws Exception {
        var testable = new TestableService(mapper, crypto, validator);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var blockingModel = mock(ChatModel.class);
        when(blockingModel.call(any(Prompt.class))).thenAnswer(inv -> {
            entered.countDown();
            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return mock(ChatResponse.class);
        });
        testable.stub = blockingModel;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        var first = java.util.concurrent.CompletableFuture.supplyAsync(() -> testable.testConnection(7L, req));
        assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS), "首个测试应已进入模型调用");
        try {
            var second = testable.testConnection(7L, req);
            assertFalse(second.ok());
            assertEquals("OTHER", second.errorKind());
            assertTrue(second.message().contains("进行中"), "同用户并发测试应被明确拒绝而非排队堆积: " + second.message());
        } finally {
            release.countDown();
        }
        assertTrue(first.get(10, java.util.concurrent.TimeUnit.SECONDS).ok());
    }

    @Test
    void testConnectionTimeoutIsHonoredViaInjectableTimeout() {
        var testable = new TestableService(mapper, crypto, validator, java.time.Duration.ofMillis(300));
        var slowModel = mock(ChatModel.class);
        when(slowModel.call(any(Prompt.class))).thenAnswer(inv -> {
            Thread.sleep(30_000);
            return mock(ChatResponse.class);
        });
        testable.stub = slowModel;
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        long start = System.nanoTime();
        var result = testable.testConnection(7L, req);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertFalse(result.ok());
        assertEquals("TIMEOUT", result.errorKind());
        assertTrue(elapsedMs < 10_000, "超时应按注入的短超时返回而非等满真实调用: " + elapsedMs + "ms");
    }

    @Test
    void testConnectionClassifiesAuthFailureAndFillsBlankFieldsFromSaved() {
        var saved = row(7L, "FAST", "saved-model");
        when(mapper.selectOne(any())).thenReturn(saved);
        var testable = new TestableService(mapper, crypto, validator);
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException("401 Unauthorized: invalid api key sk-saved-secret-9999"));
        testable.stub = model;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setTier("FAST");
        var result = testable.testConnection(7L, req);
        assertFalse(result.ok());
        assertEquals("AUTH", result.errorKind());
        // 留白字段从已存配置补齐（含解密后的 Key），且错误信息不回显明文 Key
        assertEquals("sk-saved-secret-9999", testable.seenApiKey);
        assertEquals("saved-model", testable.seenModel);
        assertFalse(result.message().contains("sk-saved-secret-9999"));
    }

    @Test
    void saveWithoutCryptoReportsConfigErrorWithoutEnvVarLeak() {
        // DEF-03：未配置加密 Key 时保存应报「配置类错误」，不向用户暴露环境变量名
        var noCrypto = new UserModelCrypto((String) null);
        var noCryptoService = new UserModelConfigService(mapper, noCrypto, validator);
        when(mapper.selectOne(any())).thenReturn(null);
        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigUpsertRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-x");
        req.setModel("m1");

        var ex = assertThrows(BusinessException.class,
                () -> noCryptoService.upsertForUser(7L, "FAST", req));
        assertEquals(50001, ex.getCode());
        assertFalse(ex.getMessage().contains("NOVEL_USER_MODEL_ENCRYPTION_KEY"));
        assertTrue(ex.getMessage().contains("未启用"));
    }

    @Test
    void featureStatusReflectsCryptoAndLoopbackFlags() {
        // DEF-03：前端预检接口——自配启用与回环放行状态可查询
        var enabled = service.featureStatus();
        assertTrue(enabled.selfConfigEnabled());

        var disabled = new UserModelConfigService(mapper, new UserModelCrypto((String) null),
                new UserModelConfigValidator(false, true, List.of(11434))).featureStatus();
        assertFalse(disabled.selfConfigEnabled());
        assertTrue(disabled.allowLoopback());
    }

    @Test
    void testConnectionIsRateLimitedPerUser() {
        // DEF-11：测试连接出站面需频控（同用户每分钟上限），超限抛 42900
        var redis = mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        var valueOps = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L);

        var testable = new TestableService(mapper, crypto, validator,
                java.time.Duration.ofSeconds(15), redis);
        testable.stub = mock(ChatModel.class);
        when(testable.stub.call(any(Prompt.class))).thenReturn(mock(ChatResponse.class));

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        for (int i = 0; i < 10; i++) {
            assertTrue(testable.testConnection(7L, req).ok());
        }
        BusinessException ex = assertThrows(BusinessException.class, () -> testable.testConnection(7L, req));
        assertEquals(com.linpj.novel.create.common.exception.ErrorCode.TOO_MANY_REQUESTS.getCode(), ex.getCode());
    }

    @Test
    void testConnectionErrorDoesNotEchoInternalUrl() {
        // DEF-04：连接错误信息不得回显完整内部 URL（探测面收敛）
        var testable = new TestableService(mapper, crypto, validator);
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException(
                "I/O error on POST request for \"http://127.0.0.1:9/v1/v1/chat/completions\": Connection refused"));
        testable.stub = model;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        var result = testable.testConnection(7L, req);
        assertFalse(result.ok());
        assertFalse(result.message().contains("http://"), "不得回显 URL: " + result.message());
        assertFalse(result.message().contains("https://"), "不得回显 URL: " + result.message());
        assertTrue(result.message().contains("Connection refused"));
    }

    @Test
    void testConnectionClassifiesModelReadTimeoutAsTimeout() {
        var testable = new TestableService(mapper, crypto, validator);
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException(
                "Read timed out", new java.net.SocketTimeoutException("Read timed out")));
        testable.stub = model;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        var result = testable.testConnection(7L, req);

        assertFalse(result.ok());
        assertEquals("TIMEOUT", result.errorKind(), "模型内部读超时应归 TIMEOUT 而非 BASE_URL: " + result.message());
    }

    @Test
    void testConnectionClassifiesAuthFromExceptionStatusCause() {
        var testable = new TestableService(mapper, crypto, validator);
        var model = mock(ChatModel.class);
        var unauthorized = org.springframework.web.client.HttpClientErrorException.create(
                org.springframework.http.HttpStatus.UNAUTHORIZED, "Denied",
                org.springframework.http.HttpHeaders.EMPTY, new byte[0], java.nio.charset.StandardCharsets.UTF_8);
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException("upstream failed", unauthorized));
        testable.stub = model;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        var result = testable.testConnection(7L, req);

        assertFalse(result.ok());
        assertEquals("AUTH", result.errorKind(), "应沿 cause 链按 HTTP 401 分类: " + result.message());
    }

    @Test
    void testConnectionClassifiesModelNotFoundFromStatusCause() {
        var testable = new TestableService(mapper, crypto, validator);
        var model = mock(ChatModel.class);
        var notFound = org.springframework.web.client.HttpClientErrorException.create(
                org.springframework.http.HttpStatus.NOT_FOUND, "Not Found",
                org.springframework.http.HttpHeaders.EMPTY,
                "{\"error\":\"model m1 does not exist\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                java.nio.charset.StandardCharsets.UTF_8);
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException("upstream failed", notFound));
        testable.stub = model;

        var req = new com.linpj.novel.create.module.user.pojo.UserModelConfigTestRequest();
        req.setBaseUrl("https://8.8.8.8/v1");
        req.setApiKey("sk-draft");
        req.setModel("m1");

        var result = testable.testConnection(7L, req);

        assertFalse(result.ok());
        assertEquals("MODEL", result.errorKind(), "应沿 cause 链按 404+模型名分类: " + result.message());
    }
}
