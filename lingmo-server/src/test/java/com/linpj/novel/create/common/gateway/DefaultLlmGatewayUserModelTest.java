package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.common.config.properties.LlmHttpTimeoutProperties;
import com.linpj.novel.create.module.creation.config.BookChatModel;
import com.linpj.novel.create.module.user.pojo.UserModelConfig;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.user.service.UserModelConfigService;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DefaultLlmGatewayUserModelTest {

    private ChatModel mainModel;
    private ChatModel bookModel;
    private UserModelConfigService configs;
    private UserModelResolver resolver;

    private UserModelConfig row(int version, String model) {
        var row = new UserModelConfig();
        row.setId(5L);
        row.setUserId(7L);
        row.setTier("FAST");
        row.setBaseUrl("https://8.8.8.8/v1");
        row.setModel(model);
        row.setEnabled(true);
        row.setVersion(version);
        return row;
    }

    private static String defaultModelOf(ChatModel model) throws Exception {
        assertTrue(model instanceof OpenAiChatModel, "用户模型应为 OpenAiChatModel，实际为 " + model.getClass());
        for (Field field : OpenAiChatModel.class.getDeclaredFields()) {
            if (ChatOptions.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                var options = (ChatOptions) field.get(model);
                if (options != null) {
                    return options.getModel();
                }
            }
        }
        return null;
    }

    @BeforeEach
    void setUp() {
        mainModel = mock(ChatModel.class);
        bookModel = mock(ChatModel.class);
        configs = mock(UserModelConfigService.class);
        var validator = mock(com.linpj.novel.create.module.user.service.UserModelConfigValidator.class);
        when(validator.normalizeBaseUrl(anyString())).thenAnswer(inv -> inv.getArgument(0));
        resolver = new UserModelResolver(configs, validator);
    }

    private DefaultLlmGateway gatewayWithResolver() {
        var factory = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        factory.addBean("userModelResolver", resolver);
        return new DefaultLlmGateway(mainModel, new BookChatModel(bookModel), null,
                factory.getBeanProvider(UserModelResolver.class));
    }

    @Test
    void platformAndNullRefsUseExistingBeans() {
        var gw = gatewayWithResolver();
        assertSame(mainModel, gw.chatModel(ModelTask.PIPELINE, null));
        assertSame(mainModel, gw.chatModel(ModelTask.PIPELINE, ModelRef.platform(7L, CreationMode.FAST)));
        assertSame(bookModel, gw.chatModel(ModelTask.BOOK_LEDGER, ModelRef.platform(7L, CreationMode.PRECISE)));
    }

    @Test
    void userRefBuildsPipelineModelWithUserModelNameAndCachesByVersion() throws Exception {
        when(configs.findById(5L)).thenReturn(row(2, "user-model-x"));
        when(configs.resolveApiKey(5L)).thenReturn("sk-user-key");
        var gw = gatewayWithResolver();
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "user-model-x");

        var first = gw.chatModel(ModelTask.PIPELINE, ref);
        assertNotSame(mainModel, first);
        assertEquals("user-model-x", defaultModelOf(first));
        assertSame(first, gw.chatModel(ModelTask.PIPELINE, ref), "同版本应命中缓存");

        // 缓存键取配置行版本：仅引用携带的版本不同（行未变）不重建（新旧引用共享行缓存）
        var nextVersion = new ModelRef(7L, CreationMode.FAST, 5L, 3, "user-model-x");
        assertSame(first, gw.chatModel(ModelTask.PIPELINE, nextVersion), "行未变时引用版本差异不重建");
    }

    @Test
    void userRefBuildsSeparateBookLedgerModel() {
        when(configs.findById(5L)).thenReturn(row(2, "user-model-x"));
        when(configs.resolveApiKey(5L)).thenReturn("sk-user-key");
        var gw = gatewayWithResolver();
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "user-model-x");

        var pipeline = gw.chatModel(ModelTask.PIPELINE, ref);
        var ledger = gw.chatModel(ModelTask.BOOK_LEDGER, ref);
        assertNotSame(pipeline, ledger);
        assertNotSame(bookModel, ledger);
    }

    @Test
    void deletedConfigFallsBackToPlatform() {
        when(configs.findById(5L)).thenReturn(null);
        var gw = gatewayWithResolver();
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "gone");
        assertSame(mainModel, gw.chatModel(ModelTask.PIPELINE, ref));
    }

    @Test
    void warmCacheDoesNotOutliveDeletedConfig() {
        when(configs.findById(5L)).thenReturn(row(2, "user-model-x"));
        when(configs.resolveApiKey(5L)).thenReturn("sk-user-key");
        var gw = gatewayWithResolver();
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "user-model-x");
        assertNotSame(mainModel, gw.chatModel(ModelTask.PIPELINE, ref), "首次解析应构建用户模型（预热缓存）");

        when(configs.findById(5L)).thenReturn(null);
        assertSame(mainModel, gw.chatModel(ModelTask.PIPELINE, ref),
                "配置已删时即使缓存尚热也必须回落平台，不得继续用已删配置的 Key");
    }

    @Test
    void decryptFailureFallsBackToPlatformInsteadOfThrowing() {
        when(configs.findById(5L)).thenReturn(row(2, "user-model-x"));
        when(configs.resolveApiKey(5L)).thenThrow(new IllegalStateException("解密失败"));
        var gw = gatewayWithResolver();
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "user-model-x");
        assertSame(mainModel, gw.chatModel(ModelTask.PIPELINE, ref));
    }

    @Test
    void versionMismatchUsesCurrentRowAndSharesCacheWithFreshRefs() throws Exception {
        when(configs.findById(5L)).thenReturn(row(3, "model-v3"));
        when(configs.resolveApiKey(5L)).thenReturn("sk-user-key");
        var gw = gatewayWithResolver();
        var staleRef = new ModelRef(7L, CreationMode.FAST, 5L, 2, "model-v2");
        var freshRef = new ModelRef(7L, CreationMode.FAST, 5L, 3, "model-v3");

        var viaStale = gw.chatModel(ModelTask.PIPELINE, staleRef);
        assertEquals("model-v3", defaultModelOf(viaStale), "快照版本落后时应以当前配置行构建（已文档化的语义）");
        assertSame(viaStale, gw.chatModel(ModelTask.PIPELINE, freshRef), "新旧引用应共享同一当前版本缓存实例");
    }

    @Test
    void gatewayWithoutResolverFallsBackToPlatform() {
        var legacy = new DefaultLlmGateway(mainModel, new BookChatModel(bookModel), null);
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "user-model-x");
        assertSame(mainModel, legacy.chatModel(ModelTask.PIPELINE, ref));
        assertSame(mainModel, legacy.chatModel(ModelTask.CRITIC), "未注入 CriticChatModel 时应优雅回落 mainModel");
    }

    @Test
    void criticTaskRoutesToDedicatedCriticChatModelWhenPresent() {
        ChatModel criticModel = mock(ChatModel.class);
        var factory = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        factory.addBean("userModelResolver", resolver);
        factory.addBean("criticDefaultChatModel", new CriticChatModel(criticModel));
        var gw = new DefaultLlmGateway(mainModel, new BookChatModel(bookModel), null,
                factory.getBeanProvider(UserModelResolver.class),
                factory.getBeanProvider(CriticChatModel.class));

        assertSame(mainModel, gw.chatModel(ModelTask.PIPELINE));
        assertSame(bookModel, gw.chatModel(ModelTask.BOOK_LEDGER));
        assertSame(criticModel, gw.chatModel(ModelTask.CRITIC));
    }

    @Test
    void userResolverRoutesTimeoutsAndObservationRegistryByTask() {
        ObservationRegistry registry = ObservationRegistry.create();
        LlmHttpTimeoutProperties timeouts = new LlmHttpTimeoutProperties();
        timeouts.setPipelineReadTimeout(Duration.ofSeconds(91));
        timeouts.setBookLedgerReadTimeout(Duration.ofSeconds(121));
        timeouts.setCriticReadTimeout(Duration.ofSeconds(61));
        var factory = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        factory.addBean("timeouts", timeouts);
        factory.addBean("observationRegistry", registry);
        var validator = mock(com.linpj.novel.create.module.user.service.UserModelConfigValidator.class);
        when(validator.normalizeBaseUrl(anyString())).thenAnswer(inv -> inv.getArgument(0));
        var taskAwareResolver = new UserModelResolver(configs, validator,
                factory.getBeanProvider(LlmHttpTimeoutProperties.class),
                factory.getBeanProvider(ObservationRegistry.class));
        when(configs.findById(5L)).thenReturn(row(2, "user-model-x"));
        when(configs.resolveApiKey(5L)).thenReturn("sk-user-key");
        var ref = new ModelRef(7L, CreationMode.FAST, 5L, 2, "user-model-x");

        ChatModel pipeline = taskAwareResolver.resolve(ModelTask.PIPELINE, ref);
        ChatModel critic = taskAwareResolver.resolve(ModelTask.CRITIC, ref);
        ChatModel ledger = taskAwareResolver.resolve(ModelTask.BOOK_LEDGER, ref);

        assertNotSame(pipeline, critic);
        assertNotSame(critic, ledger);
        assertReadTimeoutAndRegistry(pipeline, Duration.ofSeconds(91), registry);
        assertReadTimeoutAndRegistry(critic, Duration.ofSeconds(61), registry);
        assertReadTimeoutAndRegistry(ledger, Duration.ofSeconds(121), registry);
    }

    private static void assertReadTimeoutAndRegistry(ChatModel model,
                                                     Duration expectedTimeout,
                                                     ObservationRegistry expectedRegistry) {
        assertInstanceOf(OpenAiChatModel.class, model);
        assertSame(expectedRegistry, ReflectionTestUtils.getField(model, "observationRegistry"));
        OpenAiApi api = (OpenAiApi) ReflectionTestUtils.getField(model, "openAiApi");
        Object restClient = ReflectionTestUtils.getField(api, "restClient");
        Object factory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
        assertInstanceOf(JdkClientHttpRequestFactory.class, factory);
        assertEquals(expectedTimeout, ReflectionTestUtils.getField(factory, "readTimeout"));
    }
}
