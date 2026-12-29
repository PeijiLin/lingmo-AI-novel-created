package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.user.pojo.UserModelConfig;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import com.linpj.novel.create.module.user.service.UserModelConfigValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * UserModelResolver 缓存单测：验证有界 access-order LRU 淘汰与按配置逐出语义。
 */
class UserModelResolverTest {

    private UserModelConfigService configs;
    private UserModelConfigValidator validator;

    @BeforeEach
    void setUp() {
        configs = mock(UserModelConfigService.class);
        validator = mock(UserModelConfigValidator.class);
        when(validator.normalizeBaseUrl(anyString())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static UserModelConfig configRow(long configId, int version, String model) {
        UserModelConfig row = new UserModelConfig();
        row.setId(configId);
        row.setUserId(7L);
        row.setTier("FAST");
        row.setBaseUrl("https://8.8.8.8/v1");
        row.setModel(model);
        row.setEnabled(true);
        row.setVersion(version);
        return row;
    }

    private static ModelRef ref(long configId, int version, String model) {
        return new ModelRef(7L, CreationMode.FAST, configId, version, model);
    }

    @Test
    void cacheEvictsLeastRecentlyUsedEntryInsteadOfClearingEntireCache() {
        UserModelResolver resolver = new UserModelResolver(configs, validator, 2);
        when(configs.findById(1L)).thenReturn(configRow(1L, 1, "model-1"));
        when(configs.findById(2L)).thenReturn(configRow(2L, 1, "model-2"));
        when(configs.findById(3L)).thenReturn(configRow(3L, 1, "model-3"));
        when(configs.resolveApiKey(1L)).thenReturn("sk-1");
        when(configs.resolveApiKey(2L)).thenReturn("sk-2");
        when(configs.resolveApiKey(3L)).thenReturn("sk-3");

        ChatModel model1 = resolver.resolve(ModelTask.PIPELINE, ref(1L, 1, "model-1"));
        ChatModel model2 = resolver.resolve(ModelTask.PIPELINE, ref(2L, 1, "model-2"));
        // 重新访问 config 1，使其变为最近使用，config 2 成为 LRU
        assertSame(model1, resolver.resolve(ModelTask.PIPELINE, ref(1L, 1, "model-1")));
        // 插入 config 3，仅应淘汰 LRU 的 config 2
        resolver.resolve(ModelTask.PIPELINE, ref(3L, 1, "model-3"));

        assertSame(model1, resolver.resolve(ModelTask.PIPELINE, ref(1L, 1, "model-1")));
        verify(configs, times(1)).resolveApiKey(1L);

        ChatModel model2Rebuilt = resolver.resolve(ModelTask.PIPELINE, ref(2L, 1, "model-2"));
        assertNotSame(model2, model2Rebuilt);
        verify(configs, times(2)).resolveApiKey(2L);
    }

    @Test
    void deletedConfigEvictsOnlyTargetEntries() {
        UserModelResolver resolver = new UserModelResolver(configs, validator, 4);
        when(configs.findById(1L)).thenReturn(configRow(1L, 1, "model-1"));
        when(configs.findById(2L)).thenReturn(configRow(2L, 1, "model-2"));
        when(configs.resolveApiKey(1L)).thenReturn("sk-1");
        when(configs.resolveApiKey(2L)).thenReturn("sk-2");

        ChatModel model1 = resolver.resolve(ModelTask.PIPELINE, ref(1L, 1, "model-1"));
        ChatModel model2 = resolver.resolve(ModelTask.PIPELINE, ref(2L, 1, "model-2"));

        when(configs.findById(1L)).thenReturn(null);
        assertNull(resolver.resolve(ModelTask.PIPELINE, ref(1L, 1, "model-1")));
        assertSame(model2, resolver.resolve(ModelTask.PIPELINE, ref(2L, 1, "model-2")));
        verify(configs, times(1)).resolveApiKey(2L);

        when(configs.findById(1L)).thenReturn(configRow(1L, 1, "model-1"));
        ChatModel model1Rebuilt = resolver.resolve(ModelTask.PIPELINE, ref(1L, 1, "model-1"));
        assertNotSame(model1, model1Rebuilt);
        verify(configs, times(2)).resolveApiKey(1L);
    }
}
