package com.linpj.novel.create.service;

import com.linpj.novel.create.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UserModelConfigValidatorTest {

    private final UserModelConfigValidator strict = new UserModelConfigValidator(false);
    private final UserModelConfigValidator allowPrivate = new UserModelConfigValidator(true);

    @Test
    void acceptsPublicHttpsAndStripsTrailingSlash() {
        assertEquals("https://8.8.8.8/v1", strict.normalizeBaseUrl("https://8.8.8.8/v1/"));
        assertEquals("https://8.8.8.8", strict.normalizeBaseUrl("https://8.8.8.8"));
    }

    @Test
    void acceptsLoopbackHttpForLocalModels() {
        assertEquals("http://127.0.0.1:11434/v1", strict.normalizeBaseUrl("http://127.0.0.1:11434/v1"));
        assertDoesNotThrow(() -> strict.normalizeBaseUrl("http://localhost:11434/v1"));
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
