package com.linpj.novel.create.common.gateway;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * ModelBuilders 构建单测：两条通道都能离线构建（不触发网络）。
 */
class ModelBuildersTest {

    @Test
    void openAiDefaultBuilds() {
        assertNotNull(ModelBuilders.openAiDefault("http://localhost:1", "test-key", "test-model"));
    }

    @Test
    void singleAttemptBuilds() {
        assertNotNull(ModelBuilders.singleAttempt("http://localhost:1", "test-key", "test-model"));
    }
}