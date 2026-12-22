package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.common.utils.DraftStreamSanitizer;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSE 进度发射器测试：事件命名、丢弃模式、断连容错
 *
 * @author HL
 */
class ProgressEmitterTest {

    @Test
    void emitsStageAndContentEventsWithCorrectNames() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create();
        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        emitter.asFlux()
                .doOnNext(received::add)
                .doOnComplete(done::countDown)
                .subscribe();

        emitter.emitStage(StageEvent.started(StageCode.WRITING, 1, 1));
        emitter.emitContent("夜色渐沉");
        emitter.complete();

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(2, received.size());
        assertEquals("stage", received.get(0).event());
        assertTrue(received.get(0).data().contains("\"code\":\"WRITING\""));
        assertEquals("content", received.get(1).event());
        assertTrue(received.get(1).data().contains("夜色渐沉"));
    }

    @Test
    void contentFilterHoldsSplitMarkersUntilTheWholeCommentArrives() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create();
        emitter.setContentFilter(new DraftStreamSanitizer());
        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        emitter.asFlux()
                .doOnNext(received::add)
                .doOnComplete(done::countDown)
                .subscribe();

        emitter.emitContent("正文<!--plot: 秘密");
        emitter.emitContent("-->之后");
        emitter.flushContent();
        emitter.complete();

        assertTrue(done.await(5, TimeUnit.SECONDS));
        // 内容合并（S1）后两段小文本合成一个事件：顺序与过滤语义不变，计数减少
        assertEquals(1, received.size());
        assertTrue(received.get(0).data().contains("正文"));
        assertTrue(received.get(0).data().contains("之后"));
        assertEquals(false, received.get(0).data().contains("plot"));
    }

    /** 订阅收集 helper：返回收集列表与完成闩 */
    private java.util.concurrent.atomic.AtomicReference<CopyOnWriteArrayList<ServerSentEvent<String>>> collect(
            ProgressEmitter emitter) {
        var received = new CopyOnWriteArrayList<ServerSentEvent<String>>();
        emitter.asFlux().doOnNext(received::add).subscribe();
        return new java.util.concurrent.atomic.AtomicReference<>(received);
    }

    /** 取 content 事件的文本并按序拼接 */
    private String joinedContentText(java.util.List<ServerSentEvent<String>> received) {
        StringBuilder sb = new StringBuilder();
        for (ServerSentEvent<String> event : received) {
            if ("content".equals(event.event())) {
                @SuppressWarnings("unchecked")
                java.util.Map<String, Object> map =
                        com.linpj.novel.create.common.utils.JsonUtil.fromJson(event.data(), java.util.Map.class);
                sb.append(map.get("text"));
            }
        }
        return sb.toString();
    }

    @Test
    void rapidChunksMergeByCharThreshold() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(java.time.Duration.ofSeconds(5), 64);
        var receivedRef = collect(emitter);
        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            emitter.emitContent("字字");
            expected.append("字字");
        }
        emitter.complete();
        Thread.sleep(300);

        var received = receivedRef.get();
        long contentEvents = received.stream().filter(e -> "content".equals(e.event())).count();
        assertTrue(contentEvents <= 20, "合并后事件数应≤原数/5，实际 " + contentEvents);
        assertEquals(expected.toString(), joinedContentText(received), "合并文本须与原始序列全等");
    }

    @Test
    void mergeFlushesBeforeStageEventPreservingOrder() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(java.time.Duration.ofSeconds(5), 64);
        var receivedRef = collect(emitter);

        emitter.emitContent("甲");
        emitter.emitStage(StageEvent.revision(StageCode.WRITING, 1));
        emitter.emitContent("乙");
        emitter.complete();
        Thread.sleep(300);

        var received = receivedRef.get();
        assertEquals(3, received.size());
        assertEquals("content", received.get(0).event());
        assertEquals("stage", received.get(1).event());
        assertEquals("content", received.get(2).event());
        assertEquals("甲乙", joinedContentText(received));
    }

    @Test
    void mergeDisabledWhenWindowZero() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(java.time.Duration.ZERO, 0);
        var receivedRef = collect(emitter);
        for (int i = 0; i < 10; i++) {
            emitter.emitContent("块" + i);
        }
        emitter.complete();
        Thread.sleep(300);

        long contentEvents = receivedRef.get().stream().filter(e -> "content".equals(e.event())).count();
        assertEquals(10, contentEvents, "合并关闭时逐 chunk 直发");
    }

    @Test
    void mergeFlushesOnTimeWindowExpiry() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(java.time.Duration.ofMillis(30), 100000);
        var receivedRef = collect(emitter);

        emitter.emitContent("一");
        Thread.sleep(80);
        emitter.emitContent("二");
        emitter.complete();
        Thread.sleep(300);

        var received = receivedRef.get();
        long contentEvents = received.stream().filter(e -> "content".equals(e.event())).count();
        assertEquals(2, contentEvents, "窗口过期后第二次写入应先刷出第一批");
        assertEquals("一二", joinedContentText(received));
    }

    @Test
    void heartbeatCommentsArriveDuringSilenceAndStopOnComplete() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(
                java.time.Duration.ofMillis(50), 64, java.time.Duration.ofMillis(30));
        var receivedRef = collect(emitter);

        emitter.startHeartbeat();
        Thread.sleep(220);
        emitter.complete();
        Thread.sleep(150);

        var received = receivedRef.get();
        long heartbeats = received.stream().filter(e -> e.event() == null).count();
        assertTrue(heartbeats >= 3, "静默期应周期收到注释心跳，实际 " + heartbeats);
        assertEquals(0, received.stream().filter(e -> "content".equals(e.event())).count(),
                "心跳不得夹带 content 事件");
        int afterComplete = received.size();
        Thread.sleep(120);
        assertEquals(afterComplete, received.size(), "complete 后不得再发心跳");
    }

    @Test
    void heartbeatDisabledWithZeroInterval() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(
                java.time.Duration.ofMillis(50), 64, java.time.Duration.ZERO);
        var receivedRef = collect(emitter);

        emitter.startHeartbeat();
        Thread.sleep(150);
        emitter.complete();
        Thread.sleep(100);

        assertEquals(0, receivedRef.get().size(), "间隔为零 = 关闭心跳");
    }

    @Test
    void heartbeatStartIsIdempotentAndDiscardingIsNoOp() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create(
                java.time.Duration.ofMillis(50), 64, java.time.Duration.ofMillis(30));
        var receivedRef = collect(emitter);
        emitter.startHeartbeat();
        emitter.startHeartbeat();
        Thread.sleep(150);
        emitter.complete();

        assertTrue(receivedRef.get().stream().filter(e -> e.event() == null).count() >= 2,
                "重复 start 不应翻倍建调度器（只需有帧）");
        assertDoesNotThrow(() -> {
            ProgressEmitter.discarding().startHeartbeat();
            ProgressEmitter.discarding().complete();
        });
    }

    @Test
    void discardingModeSwallowsAllEvents() {
        ProgressEmitter emitter = ProgressEmitter.discarding();

        // 异步模式不产生 SSE：所有发射方法应为无副作用的 no-op
        assertDoesNotThrow(() -> {
            emitter.emitStage(StageEvent.completed(false, null));
            emitter.emitContent("text");
            emitter.complete();
            emitter.error(new RuntimeException("should be swallowed"));
        });
    }

    @Test
    void errorSignalPropagatesToSubscriber() throws Exception {
        ProgressEmitter emitter = ProgressEmitter.create();
        CountDownLatch done = new CountDownLatch(1);
        CopyOnWriteArrayList<Throwable> errors = new CopyOnWriteArrayList<>();
        emitter.asFlux().doOnError(t -> {
            errors.add(t);
            done.countDown();
        }).subscribe();

        emitter.error(new IllegalStateException("管道异常"));
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(1, errors.size());
    }

    @Test
    void agentEventUsesSingleChannelWithKindDiscriminator() throws Exception {
        // 自主性改造 R0：七类 agent 进度收敛为单一 "agent" 事件通道 + kind 判别字段；
        // 老事件（stage/content）零改动——向后兼容
        ProgressEmitter emitter = ProgressEmitter.create();
        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        emitter.asFlux()
                .doOnNext(received::add)
                .doOnComplete(done::countDown)
                .subscribe();

        emitter.emitContent("夜色渐沉");
        emitter.emitAgent(com.linpj.novel.create.module.creation.pipeline.model.AgentEvent.toolCall(
                9L, "CRITIC:1", 1, "canon.query",
                java.util.Map.of("reason", "核对角色左臂伤势")));
        emitter.emitAgent(com.linpj.novel.create.module.creation.pipeline.model.AgentEvent.toolResult(
                9L, "CRITIC:1", 1, 55L, "canon.query", true, null));
        emitter.emitAgent(null); // null 事件直接吞掉
        emitter.complete();

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(3, received.size());
        assertEquals("agent", received.get(1).event());
        assertTrue(received.get(1).data().contains("\"kind\":\"TOOL_CALL\""));
        assertTrue(received.get(1).data().contains("canon.query"));
        assertTrue(received.get(1).data().contains("\"nodeId\":\"CRITIC:1\""));
        assertEquals("agent", received.get(2).event());
        assertTrue(received.get(2).data().contains("\"kind\":\"TOOL_RESULT\""));
        assertTrue(received.get(2).data().contains("\"receiptId\":55"));
        assertTrue(received.get(2).data().contains("\"ok\":true"));
    }

    @Test
    void discardingModeSwallowsAgentEvents() {
        // 异步任务不带 SSE：agent 事件同样走丢弃模式
        ProgressEmitter emitter = ProgressEmitter.discarding();
        assertDoesNotThrow(() -> {
            emitter.emitAgent(com.linpj.novel.create.module.creation.pipeline.model.AgentEvent.step(
                    9L, "CRITIC:1", 1, "DONE", null));
            emitter.emitAgent(com.linpj.novel.create.module.creation.pipeline.model.AgentEvent.askHuman(
                    9L, "CRITIC:1", 2, java.util.Map.of("question", "主角是否知道密道存在？")));
            emitter.emitAgent(null);
        });
    }

    @Test
    void unsubscribedEmitterDoesNotBlockPipeline() {
        // 客户端断连后再 emit：tryEmitNext 静默丢弃，不抛异常（管道继续跑，产物照常落库）
        ProgressEmitter emitter = ProgressEmitter.create();
        var subscription = emitter.asFlux().subscribe();
        subscription.dispose();

        assertDoesNotThrow(() -> {
            emitter.emitContent("no one is listening");
            emitter.emitStage(StageEvent.completed(false, null));
            emitter.complete();
        });
    }

    @Test
    void sharedDiscardingInstanceIsSafeForConcurrentTasks() throws Exception {
        // discarding() 返回共享单例：并发任务同时发射不应相互干扰或抛错
        ProgressEmitter a = ProgressEmitter.discarding();
        ProgressEmitter b = ProgressEmitter.discarding();
        assertEquals(a, b);

        Runnable task = () -> {
            for (int i = 0; i < 100; i++) {
                a.emitContent("x" + i);
                b.emitContent("y" + i);
            }
        };
        Thread t1 = new Thread(task);
        Thread t2 = new Thread(task);
        t1.start();
        t2.start();
        t1.join(5000);
        t2.join(5000);
    }
}
