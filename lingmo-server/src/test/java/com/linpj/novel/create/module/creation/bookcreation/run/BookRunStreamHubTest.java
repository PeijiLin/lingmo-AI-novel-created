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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
        assertEquals(0, hub.activeChannelCount());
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
}
