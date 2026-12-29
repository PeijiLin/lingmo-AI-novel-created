package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.ChapterDonePayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.ConflictPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.DeltaPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.RunStatusPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.SnapshotPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.TodoPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.Disposable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 整书创作 run 级 SSE 流枢纽单元测试。
 */
class BookRunStreamHubTest {

    @AfterEach
    void cleanupTxSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void subscribe_emitsSnapshotWithInFlightBuffer_andReceivesLiveEvents() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 101L;

        hub.publishStage(runId, "ch-1", 1, "WRITING", "STARTED", 1);
        hub.publishDelta(runId, "ch-1", 1, "夜色渐沉，", false);
        hub.publishDelta(runId, "ch-1", 1, "长风掠过山脊。", false);

        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch gotSnapshot = new CountDownLatch(1);
        CountDownLatch gotAll = new CountDownLatch(3);

        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    received.add(sse);
                    if (BookRunStreamEvent.SNAPSHOT.equals(sse.event())) {
                        gotSnapshot.countDown();
                    }
                    gotAll.countDown();
                })
                .subscribe();
        try {
            assertTrue(gotSnapshot.await(2, TimeUnit.SECONDS));

            hub.publishDelta(runId, "ch-1", 1, "灯火熄灭。", false);
            hub.publishChapterDone(runId, "ch-1", 1, "COMPLETED", 88L, 16);

            assertTrue(gotAll.await(2, TimeUnit.SECONDS));
            assertEquals(3, received.size());

            ServerSentEvent<String> snapshotSse = received.get(0);
            assertEquals(BookRunStreamEvent.SNAPSHOT, snapshotSse.event());
            SnapshotPayload snapshot = JsonUtil.fromJson(snapshotSse.data(), SnapshotPayload.class);
            assertEquals(runId, snapshot.runId());
            assertTrue(snapshot.ts() > 0);
            assertEquals(1, snapshot.chapters().size());
            var chapter = snapshot.chapters().get(0);
            assertEquals("ch-1", chapter.chapterKey());
            assertEquals(1, chapter.ordinal());
            assertEquals("WRITING", chapter.stage());
            assertEquals("STARTED", chapter.status());
            assertEquals(1, chapter.round());
            assertEquals("夜色渐沉，长风掠过山脊。", chapter.text());
            assertEquals(ChapterText.countWords("夜色渐沉，长风掠过山脊。"), chapter.wordCount());

            ServerSentEvent<String> deltaSse = received.get(1);
            assertEquals(BookRunStreamEvent.DELTA, deltaSse.event());
            DeltaPayload delta = JsonUtil.fromJson(deltaSse.data(), DeltaPayload.class);
            assertEquals("灯火熄灭。", delta.text());

            ServerSentEvent<String> doneSse = received.get(2);
            assertEquals(BookRunStreamEvent.CHAPTER_DONE, doneSse.event());
            ChapterDonePayload done = JsonUtil.fromJson(doneSse.data(), ChapterDonePayload.class);
            assertEquals("COMPLETED", done.status());
            assertEquals(88L, done.candidateId());
            assertEquals(16, done.actualWords());

            long id0 = Long.parseLong(snapshotSse.id());
            long id1 = Long.parseLong(deltaSse.id());
            long id2 = Long.parseLong(doneSse.id());
            assertTrue(id0 < id1 && id1 < id2, "SSE id 必须单调递增: " + List.of(id0, id1, id2));
        } finally {
            sub.dispose();
        }
    }

    @Test
    void deltaReset_clearsPreviousRoundBuffer_insteadOfConcatenating() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 102L;

        hub.publishDelta(runId, "ch-2", 2, "第一轮", false);
        hub.publishDelta(runId, "ch-2", 2, "第二轮", true);

        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch gotSnapshot = new CountDownLatch(1);
        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    received.add(sse);
                    gotSnapshot.countDown();
                })
                .subscribe();
        try {
            assertTrue(gotSnapshot.await(2, TimeUnit.SECONDS));
            assertEquals(1, received.size());
            SnapshotPayload snapshot = JsonUtil.fromJson(received.get(0).data(), SnapshotPayload.class);
            assertEquals(1, snapshot.chapters().size());
            assertEquals("第二轮", snapshot.chapters().get(0).text());
        } finally {
            sub.dispose();
        }
    }

    @Test
    void deltaBuffer_capsAt50000Chars_withoutThrowing() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 103L;
        String chunk = "字".repeat(10_000);

        assertDoesNotThrow(() -> {
            for (int i = 0; i < 6; i++) {
                hub.publishDelta(runId, "ch-3", 3, chunk, false);
            }
        });

        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch gotSnapshot = new CountDownLatch(1);
        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    received.add(sse);
                    gotSnapshot.countDown();
                })
                .subscribe();
        try {
            assertTrue(gotSnapshot.await(2, TimeUnit.SECONDS));
            SnapshotPayload snapshot = JsonUtil.fromJson(received.get(0).data(), SnapshotPayload.class);
            assertEquals(1, snapshot.chapters().size());
            String buffered = snapshot.chapters().get(0).text();
            assertNotNull(buffered);
            assertTrue(buffered.length() <= BookRunStreamHub.MAX_BUFFER_CHARS,
                    "缓冲长度应受限于 50000，实际=" + buffered.length());
            assertEquals(BookRunStreamHub.MAX_BUFFER_CHARS, buffered.length());
        } finally {
            sub.dispose();
        }
    }

    @Test
    void chapterDone_evictsChapterBuffer_andLastSubscriberCancelCleansEmptyChannel() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 104L;

        hub.publishStage(runId, "ch-4", 4, "WRITING", "STARTED", 1);
        hub.publishDelta(runId, "ch-4", 4, "在途草稿", false);

        CountDownLatch gotSnapshot = new CountDownLatch(1);
        CountDownLatch gotDone = new CountDownLatch(1);
        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    if (BookRunStreamEvent.SNAPSHOT.equals(sse.event())) {
                        gotSnapshot.countDown();
                    } else if (BookRunStreamEvent.CHAPTER_DONE.equals(sse.event())) {
                        gotDone.countDown();
                    }
                })
                .subscribe();

        assertTrue(gotSnapshot.await(2, TimeUnit.SECONDS));
        assertEquals(1, hub.activeChannelCount());

        hub.publishChapterDone(runId, "ch-4", 4, "COMPLETED", 99L, 4);
        assertTrue(gotDone.await(2, TimeUnit.SECONDS));

        sub.dispose();
        assertEquals(0, hub.activeChannelCount());

        // 再次订阅时快照应为空（在途缓冲已被 chapter_done 驱逐）
        CopyOnWriteArrayList<ServerSentEvent<String>> secondReceived = new CopyOnWriteArrayList<>();
        CountDownLatch gotSecondSnapshot = new CountDownLatch(1);
        Disposable sub2 = hub.subscribe(runId)
                .doOnNext(sse -> {
                    secondReceived.add(sse);
                    gotSecondSnapshot.countDown();
                })
                .subscribe();
        try {
            assertTrue(gotSecondSnapshot.await(2, TimeUnit.SECONDS));
            SnapshotPayload snapshot = JsonUtil.fromJson(secondReceived.get(0).data(), SnapshotPayload.class);
            assertTrue(snapshot.chapters().isEmpty());
        } finally {
            sub2.dispose();
        }
        assertEquals(0, hub.activeChannelCount());
    }

    @Test
    void afterCommit_defersPublishUntilTransactionCommits_andDiscardsOnRollback() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 105L;

        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch gotSnapshot = new CountDownLatch(1);
        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    received.add(sse);
                    gotSnapshot.countDown();
                })
                .subscribe();
        try {
            assertTrue(gotSnapshot.await(2, TimeUnit.SECONDS));
            received.clear();

            // 场景 1：事务内发布，提交前不可见，afterCommit 后可见
            TransactionSynchronizationManager.initSynchronization();
            hub.publishConflict(runId, "ch-5", 5, "角色设定冲突", 2);
            assertEquals(0, received.size(), "事务提交前不应推送 conflict 事件");

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            }
            TransactionSynchronizationManager.clearSynchronization();

            assertEquals(1, received.size(), "afterCommit 后应推送 1 条 conflict 事件");
            assertEquals(BookRunStreamEvent.CONFLICT, received.get(0).event());
            ConflictPayload conflict = JsonUtil.fromJson(received.get(0).data(), ConflictPayload.class);
            assertEquals("角色设定冲突", conflict.summary());
            assertEquals(2, conflict.issueCount());

            // 场景 2：事务回滚时丢弃，不推送
            received.clear();
            TransactionSynchronizationManager.initSynchronization();
            hub.publishConflict(runId, "ch-5", 5, "应回滚丢弃的冲突", 1);
            assertEquals(0, received.size());

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            TransactionSynchronizationManager.clearSynchronization();

            assertEquals(0, received.size(), "事务回滚后不应推送任何事件");
        } finally {
            sub.dispose();
        }
    }

    @Test
    void subscribe_emitsHeartbeatPingOnConfiguredInterval() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ofMillis(30));
        long runId = 106L;

        CountDownLatch gotPing = new CountDownLatch(1);
        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    if ("ping".equals(sse.comment())) {
                        gotPing.countDown();
                    }
                })
                .subscribe();
        try {
            assertTrue(gotPing.await(2, TimeUnit.SECONDS), "应在配置间隔内发出 ping 心跳注释帧");
        } finally {
            sub.dispose();
        }
        awaitActiveChannelCountZero(hub);
    }

    @Test
    void publishDelta_emptyWithoutReset_doesNotAllocateChannel() {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);

        hub.publishDelta(111L, "ch-empty", 1, "", false);
        hub.publishDelta(111L, "ch-empty", 1, null, false);

        assertEquals(0, hub.activeChannelCount(), "空 delta 且非 reset 不应分配闲置通道或缓冲");
    }

    /** Flux.merge 下的 emitter.onDispose() 可能在 onNext 返回后异步完成，故有界等待通道回收归零。 */
    private static void awaitActiveChannelCountZero(BookRunStreamHub hub) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (hub.activeChannelCount() != 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(0, hub.activeChannelCount(), "订阅取消后应在 2s 内回收空通道");
    }

    @Test
    void todoRunStatusAndClearChapterBuffer_workAndCleanEmptyChannels() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 107L;

        // 仅写入在途缓冲后显式清理，且无订阅者时应回收空通道
        hub.publishDelta(runId, "ch-7", 7, "临时文本", false);
        assertEquals(1, hub.activeChannelCount());
        hub.clearChapterBuffer(runId, "ch-7");
        assertEquals(0, hub.activeChannelCount());

        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch gotSnapshot = new CountDownLatch(1);
        Disposable sub = hub.subscribe(runId)
                .doOnNext(sse -> {
                    received.add(sse);
                    gotSnapshot.countDown();
                })
                .subscribe();
        try {
            assertTrue(gotSnapshot.await(2, TimeUnit.SECONDS));
            received.clear();

            hub.publishTodo(runId, "AUTHOR_REQUEST", "req-9", "请确认主角去向");
            hub.publishRunStatus(runId, "WAITING_AUTHOR", "AUTHOR_DECISION");

            assertEquals(2, received.size());
            assertEquals(BookRunStreamEvent.TODO, received.get(0).event());
            TodoPayload todo = JsonUtil.fromJson(received.get(0).data(), TodoPayload.class);
            assertEquals("AUTHOR_REQUEST", todo.kind());
            assertEquals("req-9", todo.id());
            assertEquals("请确认主角去向", todo.summary());

            assertEquals(BookRunStreamEvent.RUN_STATUS, received.get(1).event());
            RunStatusPayload status = JsonUtil.fromJson(received.get(1).data(), RunStatusPayload.class);
            assertEquals("WAITING_AUTHOR", status.status());
            assertEquals("AUTHOR_DECISION", status.waitingReason());
        } finally {
            sub.dispose();
        }
        assertEquals(0, hub.activeChannelCount());
    }

    @Test
    void concurrentPublishAndSynchronousDisposeInOnNext_neverDeadlocks() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 108L;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int p = 0; p < 2; p++) {
                final int worker = p;
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 150; i++) {
                        String key = "ch-" + worker;
                        hub.publishStage(runId, key, worker + 1, "WRITING", "STARTED", 1);
                        hub.publishDelta(runId, key, worker + 1, "片段" + i, false);
                        hub.publishConflict(runId, key, worker + 1, "冲突检查", 1);
                        if (i % 15 == 14) {
                            hub.publishChapterDone(runId, key, worker + 1, "COMPLETED", (long) i, 100);
                        }
                    }
                }));
            }
            for (int s = 0; s < 2; s++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 80; i++) {
                        // take(1) 在 snapshot onNext 中同步触发取消
                        hub.subscribe(runId).take(1).subscribe();

                        // 在第 2 帧 onNext 内显式同步 dispose（覆盖 sink.tryEmitNext -> onNext -> dispose 链路）
                        AtomicReference<Disposable> subRef = new AtomicReference<>();
                        AtomicInteger count = new AtomicInteger();
                        Disposable d = hub.subscribe(runId)
                                .doOnNext(sse -> {
                                    if (count.incrementAndGet() >= 2) {
                                        Disposable current = subRef.get();
                                        if (current != null) {
                                            current.dispose();
                                        }
                                    }
                                })
                                .subscribe();
                        subRef.set(d);
                        if (count.get() >= 2) {
                            d.dispose();
                        }
                        d.dispose();
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        hub.clearChapterBuffer(runId, "ch-0");
        hub.clearChapterBuffer(runId, "ch-1");
        assertEquals(0, hub.activeChannelCount());
    }

    @Test
    void concurrentEventDuringSnapshotOnNext_isBufferedAndDeliveredInOrder() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 109L;

        hub.publishStage(runId, "ch-9", 9, "WRITING", "STARTED", 1);
        hub.publishDelta(runId, "ch-9", 9, "初始文本", false);

        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        CountDownLatch allReceived = new CountDownLatch(4);
        CountDownLatch concurrentPublished = new CountDownLatch(1);
        ExecutorService publisherExecutor = Executors.newSingleThreadExecutor();

        Disposable sub = null;
        try {
            sub = hub.subscribe(runId)
                    .doOnNext(sse -> {
                        received.add(sse);
                        if (BookRunStreamEvent.SNAPSHOT.equals(sse.event())) {
                            // 在 snapshot 的 onNext 尚未返回时于另一线程触发实时事件，验证交接期零丢帧且保序
                            publisherExecutor.submit(() -> {
                                try {
                                    hub.publishConflict(runId, "ch-9", 9, "交接期冲突", 1);
                                    hub.publishDelta(runId, "ch-9", 9, "交接期增量", false);
                                    hub.publishChapterDone(runId, "ch-9", 9, "COMPLETED", 77L, 8);
                                } finally {
                                    concurrentPublished.countDown();
                                }
                            });
                            try {
                                assertTrue(concurrentPublished.await(2, TimeUnit.SECONDS));
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError(e);
                            }
                        }
                        allReceived.countDown();
                    })
                    .subscribe();

            assertTrue(allReceived.await(2, TimeUnit.SECONDS));
            assertEquals(4, received.size());
            assertEquals(BookRunStreamEvent.SNAPSHOT, received.get(0).event());
            assertEquals(BookRunStreamEvent.CONFLICT, received.get(1).event());
            assertEquals(BookRunStreamEvent.DELTA, received.get(2).event());
            assertEquals(BookRunStreamEvent.CHAPTER_DONE, received.get(3).event());

            SnapshotPayload snapshot = JsonUtil.fromJson(received.get(0).data(), SnapshotPayload.class);
            assertEquals("初始文本", snapshot.chapters().get(0).text());

            long id0 = Long.parseLong(received.get(0).id());
            long id1 = Long.parseLong(received.get(1).id());
            long id2 = Long.parseLong(received.get(2).id());
            long id3 = Long.parseLong(received.get(3).id());
            assertTrue(id0 < id1 && id1 < id2 && id2 < id3,
                    "交接期事件 id 必须严格递增: " + List.of(id0, id1, id2, id3));
        } finally {
            if (sub != null) {
                sub.dispose();
            }
            publisherExecutor.shutdownNow();
        }
        assertEquals(0, hub.activeChannelCount());
    }

    @Test
    void terminalContinuityStage_evictsChannelAndDoesNotPolluteReconnectSnapshot() throws Exception {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        for (String terminalStatus : List.of("COMPLETED", "CONFLICT", "FAILED")) {
            long runId = 200L + terminalStatus.hashCode();
            // 1) 无订阅者场景：STARTED 建立缓冲，终态后自动回收通道
            hub.publishStage(runId, "ch-1", 1, "CONTINUITY", "STARTED", 1);
            assertEquals(1, hub.activeChannelCount());
            hub.publishStage(runId, "ch-1", 1, "CONTINUITY", terminalStatus, 1);
            assertEquals(0, hub.activeChannelCount(), "无订阅者时 CONTINUITY " + terminalStatus + " 应回收通道");

            // 2) 有订阅者场景：订阅者收到终态事件，但重连快照不含已完成 CONTINUITY 缓冲，退订后通道归零
            CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
            Disposable sub = hub.subscribe(runId).doOnNext(received::add).subscribe();
            try {
                hub.publishStage(runId, "ch-1", 1, "CONTINUITY", "STARTED", 1);
                hub.publishStage(runId, "ch-1", 1, "CONTINUITY", terminalStatus, 1);
                assertTrue(received.stream().anyMatch(sse ->
                        BookRunStreamEvent.STAGE.equals(sse.event())
                                && sse.data() != null
                                && sse.data().contains("\"status\":\"" + terminalStatus + "\"")));

                ServerSentEvent<String> reconnectSnapshot = hub.subscribe(runId).blockFirst(Duration.ofSeconds(2));
                assertNotNull(reconnectSnapshot);
                SnapshotPayload payload = JsonUtil.fromJson(reconnectSnapshot.data(), SnapshotPayload.class);
                assertTrue(payload.chapters().isEmpty(),
                        "重连快照不应残留已结束的 CONTINUITY(" + terminalStatus + ") 缓冲");
            } finally {
                sub.dispose();
            }
            assertEquals(0, hub.activeChannelCount(), "订阅者断开后 CONTINUITY " + terminalStatus + " 不应泄漏通道");
        }
    }

    @Test
    void publishStageAndClearChapterBuffer_deferUntilAfterCommit_andDiscardOnRollback() {
        BookRunStreamHub hub = new BookRunStreamHub(Duration.ZERO);
        long runId = 110L;
        CopyOnWriteArrayList<ServerSentEvent<String>> received = new CopyOnWriteArrayList<>();
        Disposable sub = hub.subscribe(runId).doOnNext(received::add).subscribe();
        try {
            received.clear();

            // 1) 回滚事务内的 publishStage 不得推送事件或写入 liveBuffers
            TransactionSynchronizationManager.initSynchronization();
            hub.publishStage(runId, "ch-rb", 1, "WRITING", "STARTED", 1);
            assertEquals(0, received.size());
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            TransactionSynchronizationManager.clearSynchronization();
            assertEquals(0, received.size());
            SnapshotPayload afterRollback = JsonUtil.fromJson(
                    hub.subscribe(runId).blockFirst(Duration.ofSeconds(2)).data(), SnapshotPayload.class);
            assertTrue(afterRollback.chapters().isEmpty(), "回滚的 stage 不应污染 liveBuffers");

            // 2) 提交事务内的 publishStage 在 afterCommit 后推送并写入 liveBuffers
            TransactionSynchronizationManager.initSynchronization();
            hub.publishStage(runId, "ch-ok", 2, "CONTINUITY", "STARTED", 1);
            assertEquals(0, received.size());
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            }
            TransactionSynchronizationManager.clearSynchronization();
            assertEquals(1, received.size());
            assertEquals(BookRunStreamEvent.STAGE, received.get(0).event());
            SnapshotPayload afterCommit = JsonUtil.fromJson(
                    hub.subscribe(runId).blockFirst(Duration.ofSeconds(2)).data(), SnapshotPayload.class);
            assertEquals(1, afterCommit.chapters().size());
            assertEquals("ch-ok", afterCommit.chapters().get(0).chapterKey());

            // 3) 回滚事务内的 clearChapterBuffer 不得清掉在途缓冲；提交后才清理
            TransactionSynchronizationManager.initSynchronization();
            hub.clearChapterBuffer(runId, "ch-ok");
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            TransactionSynchronizationManager.clearSynchronization();
            SnapshotPayload stillPresent = JsonUtil.fromJson(
                    hub.subscribe(runId).blockFirst(Duration.ofSeconds(2)).data(), SnapshotPayload.class);
            assertEquals(1, stillPresent.chapters().size(), "回滚的 clearChapterBuffer 不得清掉在途缓冲");

            TransactionSynchronizationManager.initSynchronization();
            hub.clearChapterBuffer(runId, "ch-ok");
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            }
            TransactionSynchronizationManager.clearSynchronization();
            SnapshotPayload cleared = JsonUtil.fromJson(
                    hub.subscribe(runId).blockFirst(Duration.ofSeconds(2)).data(), SnapshotPayload.class);
            assertTrue(cleared.chapters().isEmpty(), "afterCommit 后 clearChapterBuffer 应清掉在途缓冲");
        } finally {
            sub.dispose();
        }
        assertEquals(0, hub.activeChannelCount());
    }
}
