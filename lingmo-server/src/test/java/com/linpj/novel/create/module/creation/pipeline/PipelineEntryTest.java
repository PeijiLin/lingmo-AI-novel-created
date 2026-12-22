package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.common.config.properties.PipelineFeatures;
import com.linpj.novel.create.module.creation.pipeline.model.AsyncCreationTaskMessage;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管道入口（Task 8 自 CreationPipelineService 拆出）：
 * 入参规范化（预览默认指令/模式缺省 FAST/重写轮数钳制 1..3）、
 * 同步 SSE 建任务+订阅执行、异步 PENDING 建任务+投递、消费端直跑、
 * 可观测外膜（无上下文时 task-<id> 兜底 traceId + 执行指标 + MDC 还原）。
 */
class PipelineEntryTest {

    private final CreationTaskService creationTaskService = mock(CreationTaskService.class);
    private final CreationEventProducer creationEventProducer = mock(CreationEventProducer.class);
    private final ModeOrchestrator modeOrchestrator = mock(ModeOrchestrator.class);
    private final PipelineFeatures pipelineFeatures = mock(PipelineFeatures.class);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private PipelineEntry entry() {
        return new PipelineEntry(creationTaskService, creationEventProducer, modeOrchestrator,
                pipelineFeatures, null, Schedulers.boundedElastic(), new PipelineMetrics(meterRegistry));
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    private PipelineRequest request() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        return request;
    }

    @Test
    void validateNormalizesDefaultsAndClampsRounds() {
        when(creationTaskService.createPendingTask(any(), any(), any(), any())).thenReturn(7L);
        PipelineRequest request = request();
        request.setPreview(true);
        request.setMaxRewriteRounds(99);

        entry().submitAsyncTask(request);

        assertEquals("请基于本书世界观、人物与前情，生成新章节的章名、简介与正文草稿。", request.getUserInput());
        assertEquals(CreationMode.FAST, request.getMode());
        assertEquals(3, request.getMaxRewriteRounds());
    }

    @Test
    void submitAsyncCreatesPendingAndSendsMessageWithTaskId() {
        when(creationTaskService.createPendingTask(any(), any(), any(), any())).thenReturn(7L);
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        PipelineRequest request = request();
        request.setMode(CreationMode.STANDARD);
        request.setUserInput("续写");

        Long taskId = entry().submitAsyncTask(request);

        assertEquals(7L, taskId);
        ArgumentCaptor<AsyncCreationTaskMessage> captor = ArgumentCaptor.forClass(AsyncCreationTaskMessage.class);
        verify(creationEventProducer).sendCreationTask(captor.capture());
        assertEquals(7L, captor.getValue().getTaskId());
    }

    @Test
    void runAsyncDelegatesWithTraceFallbackAndMetrics() {
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        AtomicReference<String> traceInside = new AtomicReference<>();
        when(modeOrchestrator.execute(any(), eq(42L), any())).thenAnswer(inv -> {
            traceInside.set(org.slf4j.MDC.get("traceId"));
            return true;
        });
        PipelineRequest request = request();
        request.setMode(CreationMode.FAST);

        entry().runAsync(42L, request);

        assertEquals("task-42", traceInside.get(), "消费线程无上下文时以 task-<id> 兜底");
        assertNull(MDC.get("traceId"), "执行后还原 MDC");
        Timer timer = meterRegistry.find("pipeline.execute.duration")
                .tag("mode", "FAST").tag("outcome", "success").timer();
        assertNotNull(timer);
        assertEquals(1, timer.count());
    }

    @Test
    void submitAsyncAppliesUserModelSnapshotFromRequestUserId() {
        var configs = mock(com.linpj.novel.create.module.user.service.UserModelConfigService.class);
        var ref = new com.linpj.novel.create.module.creation.pipeline.model.ModelRef(
                7L, CreationMode.STANDARD, 5L, 2, "user-model-x");
        when(configs.snapshot(7L, CreationMode.STANDARD)).thenReturn(ref);
        when(creationTaskService.createPendingTask(any(), any(), any(), any())).thenReturn(7L);
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        var entry = entry();
        entry.setUserModelConfigService(configs);

        PipelineRequest request = request();
        request.setMode(CreationMode.STANDARD);
        request.setUserInput("续写");
        request.setUserId(7L);
        entry.submitAsyncTask(request);

        assertEquals(ref, request.getModelRef());
        ArgumentCaptor<AsyncCreationTaskMessage> captor = ArgumentCaptor.forClass(AsyncCreationTaskMessage.class);
        verify(creationEventProducer).sendCreationTask(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals(5L, captor.getValue().getModelConfigId());
        assertEquals(2, captor.getValue().getModelConfigVersion());
        assertEquals("user-model-x", captor.getValue().getModelName());
    }

    @Test
    void submitAsyncFallsBackToLoginUserFromThreadContext() {
        var configs = mock(com.linpj.novel.create.module.user.service.UserModelConfigService.class);
        var ref = new com.linpj.novel.create.module.creation.pipeline.model.ModelRef(
                9L, CreationMode.FAST, 6L, 1, "login-user-model");
        when(configs.snapshot(9L, CreationMode.FAST)).thenReturn(ref);
        when(creationTaskService.createPendingTask(any(), any(), any(), any())).thenReturn(7L);
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        var entry = entry();
        entry.setUserModelConfigService(configs);

        PipelineRequest request = request();
        request.setUserInput("续写");
        com.linpj.novel.create.common.context.UserStatusContext.set("userId", 9L);
        try {
            entry.submitAsyncTask(request);
        } finally {
            com.linpj.novel.create.common.context.UserStatusContext.clear();
        }

        assertEquals(9L, request.getUserId(), "入口应从登录态盖章 userId");
        assertEquals(ref, request.getModelRef());
    }

    @Test
    void submitAsyncWithoutModelServiceKeepsPlatformBehavior() {
        when(creationTaskService.createPendingTask(any(), any(), any(), any())).thenReturn(7L);
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        PipelineRequest request = request();
        request.setUserInput("续写");
        request.setUserId(7L);

        entry().submitAsyncTask(request);

        assertNull(request.getModelRef(), "未注入配置服务（单测/存量装配）时保持平台路径");
    }

    @Test
    void asyncPlatformSnapshotIsNotResnapshottedAtConsumeTime() {
        var configs = mock(com.linpj.novel.create.module.user.service.UserModelConfigService.class);
        when(configs.snapshot(7L, CreationMode.FAST))
                .thenReturn(com.linpj.novel.create.module.creation.pipeline.model.ModelRef.platform(7L, CreationMode.FAST));
        when(creationTaskService.createPendingTask(any(), any(), any(), any())).thenReturn(7L);
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        var entry = entry();
        entry.setUserModelConfigService(configs);

        PipelineRequest request = request();
        request.setUserInput("续写");
        request.setUserId(7L);
        entry.submitAsyncTask(request);

        ArgumentCaptor<AsyncCreationTaskMessage> captor = ArgumentCaptor.forClass(AsyncCreationTaskMessage.class);
        verify(creationEventProducer).sendCreationTask(captor.capture());
        var restored = captor.getValue().toRequest();

        // 用户在投递后新增了 FAST 配置：消费端重拍会改用用户模型计费——不得发生
        org.mockito.Mockito.reset(configs);
        when(modeOrchestrator.execute(any(), eq(7L), any())).thenReturn(true);
        entry.runAsync(7L, restored);

        org.mockito.Mockito.verifyNoInteractions(configs);
        assertTrue(restored.getModelRef().isPlatform());
    }

    @Test
    void sseRunCreatesRunningTaskAndExecutesOnSubscribe() throws Exception {
        when(pipelineFeatures.merged(any())).thenReturn(Map.of());
        when(creationTaskService.createRunningTask(any(), any(), any(), any())).thenReturn(42L);
        CountDownLatch done = new CountDownLatch(1);
        when(modeOrchestrator.execute(any(), eq(42L), any())).thenAnswer(inv -> {
            done.countDown();
            return true;
        });
        PipelineRequest request = request();
        request.setMode(CreationMode.FAST);
        request.setUserInput("续写");

        entry().run(request).subscribe();

        assertTrue(done.await(10, TimeUnit.SECONDS), "订阅后应在弹性线程执行");
        verify(creationTaskService).createRunningTask(eq(7L), eq(11L), eq("FAST"), any());
        verify(creationTaskService, never()).createPendingTask(any(), any(), any(), any());
    }
}
