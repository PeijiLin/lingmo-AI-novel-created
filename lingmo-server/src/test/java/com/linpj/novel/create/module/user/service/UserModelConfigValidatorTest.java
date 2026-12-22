package com.linpj.novel.create.module.user.service;

import com.linpj.novel.create.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UserModelConfigValidatorTest {

    private final UserModelConfigValidator strict = new UserModelConfigValidator(false);
    private final UserModelConfigValidator allowPrivate = new UserModelConfigValidator(true);
    private final UserModelConfigValidator allowLoopback =
            new UserModelConfigValidator(false, true, List.of(11434));

    @Test
    void acceptsPublicHttpsAndStripsTrailingSlash() {
        assertEquals("https://8.8.8.8/v1", strict.normalizeBaseUrl("https://8.8.8.8/v1/"));
        assertEquals("https://8.8.8.8", strict.normalizeBaseUrl("https://8.8.8.8"));
    }

    @Test
    void loopbackIsRejectedByDefault() {
        // DEF-04：回环默认拒绝，不再无条件放行（探测面收敛）
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("http://127.0.0.1:9/v1"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("http://localhost:11434/v1"));
    }

    @Test
    void loopbackAllowedOnlyOnWhitelistedPortsWhenEnabled() {
        // 开关开启时：仅放行白名单端口（默认 11434，Ollama），其它端口仍拒
        assertEquals("http://127.0.0.1:11434/v1", allowLoopback.normalizeBaseUrl("http://127.0.0.1:11434/v1"));
        assertDoesNotThrow(() -> allowLoopback.normalizeBaseUrl("http://localhost:11434/v1"));
        assertThrows(BusinessException.class, () -> allowLoopback.normalizeBaseUrl("http://127.0.0.1:9/v1"));
        assertThrows(BusinessException.class, () -> allowLoopback.normalizeBaseUrl("http://127.0.0.1/v1"));
    }

    @Test
    void rejectsPathTraversalInBaseUrl() {
        // DEF-04：禁止 URL 路径穿越（.. / 双斜杠段）
        assertThrows(BusinessException.class, () -> allowLoopback.normalizeBaseUrl("http://127.0.0.1:11434/v1/../v2"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://8.8.8.8/v1//v2"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://8.8.8.8/.."));
    }

    @Test
    void rejectsPlainHttpToPublicHost() {
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("http://8.8.8.8/v1"));
    }

    @Test
    void rejectsPrivateAddressesByDefaultAndAllowsWhenEnabled() {
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://192.168.1.10/v1"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("http://10.0.0.5:8080/v1"));
        assertEquals("https://192.168.1.10/v1", allowPrivate.normalizeBaseUrl("https://192.168.1.10/v1"));
        assertEquals("http://10.0.0.5:8080/v1", allowPrivate.normalizeBaseUrl("http://10.0.0.5:8080/v1"));
    }

    @Test
    void alwaysRejectsLinkLocalAndCloudMetadata() {
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("http://169.254.169.254/latest"));
        assertThrows(BusinessException.class, () -> allowPrivate.normalizeBaseUrl("http://169.254.169.254/latest"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://169.254.170.2/v1"));
    }

    @Test
    void rejectsBadSchemeMissingHostAndUnresolvableHost() {
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("ftp://8.8.8.8/v1"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("8.8.8.8/v1"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://nonexistent.invalid/v1"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl(""));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl(null));
    }

    @Test
    void rejectsUserInfoQueryAndFragment() {
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://user:pass@8.8.8.8/v1"));
        assertThrows(BusinessException.class, () -> strict.normalizeBaseUrl("https://8.8.8.8/v1?x=1"));
    }

    @Test
    void validatesModelName() {
        assertDoesNotThrow(() -> strict.validateModel("deepseek-v3.2"));
        assertDoesNotThrow(() -> strict.validateModel("qwen-turbo_2024-01"));
        assertThrows(BusinessException.class, () -> strict.validateModel(""));
        assertThrows(BusinessException.class, () -> strict.validateModel(null));
        assertThrows(BusinessException.class, () -> strict.validateModel("deep seek"));
        assertThrows(BusinessException.class, () -> strict.validateModel("a".repeat(129)));
    }
}
