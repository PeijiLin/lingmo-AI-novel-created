package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.ChapterDonePayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.ChapterSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.ConflictPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.DeltaPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.RunStatusPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.SnapshotPayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.StagePayload;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamEvent.TodoPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 整书创作 run 级多播 SSE 流枢纽。
 *
 * <p>为每个存在活跃订阅或在途文本缓冲的 {@code runId} 维护独立多播通道，
 * 支持订阅首帧下发在途章节快照、多订阅者共享实时流、20 秒心跳保活与空通道自动回收。
 *
 * <p>并发锁顺序严格单向：{@code emitLock -> CHM bucket -> stateLock}（以及 {@code emitLock -> handoffLock}），
 * 避免订阅者同步取消与通道清理形成 AB-BA 死锁。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunStreamHub implements BookRunEventPublisher {

    /** 单章在途正文缓冲上限（字符数） */
    static final int MAX_BUFFER_CHARS = 50_000;

    /** 默认心跳间隔 */
    private static final Duration DEFAULT_HEARTBEAT_INTERVAL = Duration.ofSeconds(20);

    private static final Logger log = LoggerFactory.getLogger(BookRunStreamHub.class);

    private final ConcurrentHashMap<Long, RunChannel> channels = new ConcurrentHashMap<>();
    private final Duration heartbeatInterval;

    @Autowired
    public BookRunStreamHub() {
        this(DEFAULT_HEARTBEAT_INTERVAL);
    }

    /** 构造指定心跳间隔的流枢纽（间隔为 null 或 <=0 时关闭心跳，供单元测试使用） */
    BookRunStreamHub(Duration heartbeatInterval) {
        this.heartbeatInterval = heartbeatInterval == null ? Duration.ZERO : heartbeatInterval;
    }

    /**
     * 订阅指定 {@code runId} 的实时 SSE 流。
     *
     * <p>新订阅先在 {@code emitLock} 内原子完成实时通道挂接与在途快照抓取，
     * 随后在无锁状态下发出 {@code snapshot} 并按序排空快照期间到达的实时事件，
     * 确保 snapshot-to-live 交接零丢事件且不乱序。
     */
    public Flux<ServerSentEvent<String>> subscribe(long runId) {
        Flux<ServerSentEvent<String>> liveAndSnapshot = Flux.create(emitter -> {
            RunChannel channel = channels.compute(runId, (id, existing) -> {
                RunChannel ch = selectOpenOrNew(id, existing);
                ch.subscribers.incrementAndGet();
                return ch;
            });

            Object handoffLock = new Object();
            Queue<ServerSentEvent<String>> pending = new ArrayDeque<>();
            boolean[] snapshotEmitted = {false};

            Disposable sinkSub = null;
            long snapshotSeq;
            List<ChapterSnapshot> chapters;
            AtomicBoolean released = new AtomicBoolean(false);
            try {
                synchronized (channel.emitLock) {
                    sinkSub = channel.sink.asFlux().subscribe(sse -> {
                        boolean passthrough;
                        synchronized (handoffLock) {
                            if (snapshotEmitted[0]) {
                                passthrough = true;
                            } else {
                                pending.add(sse);
                                passthrough = false;
                            }
                        }
                        if (passthrough && !emitter.isCancelled()) {
                            emitter.next(sse);
                        }
                    });
                    snapshotSeq = channel.seq.incrementAndGet();
                    chapters = channel.snapshotChapters();
                }

                Disposable activeSinkSub = sinkSub;
                emitter.onDispose(() -> {
                    activeSinkSub.dispose();
                    if (released.compareAndSet(false, true)) {
                        releaseChannel(runId, channel);
                    }
                });
            } catch (Throwable t) {
                if (sinkSub != null) {
                    sinkSub.dispose();
                }
                if (released.compareAndSet(false, true)) {
                    releaseChannel(runId, channel);
                }
                throw t;
            }

            if (emitter.isCancelled()) {
                return;
            }

            String snapshotJson = JsonUtil.toJson(new SnapshotPayload(runId, chapters, now()));
            ServerSentEvent<String> snapshotSse = ServerSentEvent.<String>builder()
                    .id(Long.toString(snapshotSeq))
                    .event(BookRunStreamEvent.SNAPSHOT)
                    .data(snapshotJson)
                    .build();
            emitter.next(snapshotSse);

            while (!emitter.isCancelled()) {
                List<ServerSentEvent<String>> toFlush;
                synchronized (handoffLock) {
                    if (pending.isEmpty()) {
                        snapshotEmitted[0] = true;
                        break;
                    }
                    toFlush = new ArrayList<>(pending);
                    pending.clear();
                }
                for (ServerSentEvent<String> sse : toFlush) {
                    if (emitter.isCancelled()) {
                        break;
                    }
                    if (parseSeq(sse.id()) > snapshotSeq) {
                        emitter.next(sse);
                    }
                }
            }
        });

        if (hasHeartbeat()) {
            Flux<ServerSentEvent<String>> heartbeat = Flux.interval(heartbeatInterval)
                    .map(tick -> ServerSentEvent.<String>builder().comment("ping").build());
            return Flux.merge(liveAndSnapshot, heartbeat);
        }
        return liveAndSnapshot;
    }

    /** 当前活跃通道数（供单元测试断言回收行为） */
    int activeChannelCount() {
        return channels.size();
    }

    @Override
    public void publishStage(long runId, String chapterKey, int ordinal, String stage, String status, int round) {
        runAfterCommit("stage", runId, () -> {
            String json = JsonUtil.toJson(
                    new StagePayload(runId, chapterKey, ordinal, stage, status, round, now()));
            if (chapterKey == null) {
                emitIfSubscribed(runId, BookRunStreamEvent.STAGE, json);
                return;
            }
            if (isTerminalContinuityStage(stage, status)) {
                removeBufferAndEmitIfSubscribed(runId, chapterKey, BookRunStreamEvent.STAGE, json);
                return;
            }
            while (true) {
                RunChannel channel = channels.compute(runId, this::selectOpenOrNew);
                synchronized (channel.emitLock) {
                    synchronized (channel.stateLock) {
                        if (channel.closed) {
                            continue;
                        }
                        channel.updateStageLocked(chapterKey, ordinal, stage, status, round);
                    }
                    channel.emitLocked(BookRunStreamEvent.STAGE, json);
                    return;
                }
            }
        });
    }

    @Override
    public void publishDelta(long runId, String chapterKey, int ordinal, String text, boolean reset) {
        try {
            String safeText = text == null ? "" : text;
            boolean shouldEmit = !safeText.isEmpty() || reset;
            if (!shouldEmit) {
                return;
            }
            String json = JsonUtil.toJson(new DeltaPayload(runId, chapterKey, ordinal, safeText, reset, now()));
            if (chapterKey == null) {
                emitIfSubscribed(runId, BookRunStreamEvent.DELTA, json);
                return;
            }
            while (true) {
                RunChannel channel = channels.compute(runId, this::selectOpenOrNew);
                synchronized (channel.emitLock) {
                    synchronized (channel.stateLock) {
                        if (channel.closed) {
                            continue;
                        }
                        channel.appendDeltaLocked(chapterKey, ordinal, safeText, reset);
                    }
                    channel.emitLocked(BookRunStreamEvent.DELTA, json);
                    return;
                }
            }
        } catch (Exception e) {
            log.warn("发布 run={} chapter={} delta 事件失败，已忽略: {}", runId, chapterKey, e.getMessage(), e);
        }
    }

    @Override
    public void publishConflict(long runId, String chapterKey, int ordinal, String summary, int issueCount) {
        runAfterCommit("conflict", runId, () -> {
            String json = JsonUtil.toJson(
                    new ConflictPayload(runId, chapterKey, ordinal, summary, issueCount, now()));
            emitIfSubscribed(runId, BookRunStreamEvent.CONFLICT, json);
        });
    }

    @Override
    public void publishTodo(long runId, String kind, String id, String summary) {
        runAfterCommit("todo", runId, () -> {
            String json = JsonUtil.toJson(new TodoPayload(runId, kind, id, summary, now()));
            emitIfSubscribed(runId, BookRunStreamEvent.TODO, json);
        });
    }

    @Override
    public void publishChapterDone(long runId, String chapterKey, int ordinal, String status,
                                   Long candidateId, int actualWords) {
        runAfterCommit("chapter_done", runId, () -> {
            String json = JsonUtil.toJson(new ChapterDonePayload(
                    runId, chapterKey, ordinal, status, candidateId, actualWords, now()));
            removeBufferAndEmitIfSubscribed(runId, chapterKey, BookRunStreamEvent.CHAPTER_DONE, json);
        });
    }

    @Override
    public void publishRunStatus(long runId, String status, String waitingReason) {
        runAfterCommit("run_status", runId, () -> {
            String json = JsonUtil.toJson(new RunStatusPayload(runId, status, waitingReason, now()));
            emitIfSubscribed(runId, BookRunStreamEvent.RUN_STATUS, json);
        });
    }

    @Override
    public void clearChapterBuffer(long runId, String chapterKey) {
        if (chapterKey == null) {
            return;
        }
        runAfterCommit("clear_buffer", runId, () -> channels.computeIfPresent(runId, (id, existing) -> {
            synchronized (existing.stateLock) {
                existing.removeBufferLocked(chapterKey);
                if (existing.isIdleAndEmptyLocked()) {
                    existing.closed = true;
                    return null;
                }
                return existing;
            }
        }));
    }

    private void removeBufferAndEmitIfSubscribed(long runId, String chapterKey, String eventName, String json) {
        while (true) {
            RunChannel target = channels.get(runId);
            if (target == null) {
                return;
            }
            synchronized (target.emitLock) {
                boolean[] retry = {false};
                RunChannel remaining = channels.computeIfPresent(runId, (id, existing) -> {
                    if (existing != target) {
                        retry[0] = true;
                        return existing;
                    }
                    synchronized (target.stateLock) {
                        if (target.closed) {
                            retry[0] = true;
                            return existing;
                        }
                        if (chapterKey != null) {
                            target.removeBufferLocked(chapterKey);
                        }
                        if (target.isIdleAndEmptyLocked()) {
                            target.closed = true;
                            return null;
                        }
                        return target;
                    }
                });
                if (retry[0]) {
                    continue;
                }
                if (remaining == target && target.subscribers.get() > 0) {
                    target.emitLocked(eventName, json);
                }
                return;
            }
        }
    }

    private static boolean isTerminalContinuityStage(String stage, String status) {
        return "CONTINUITY".equals(stage)
                && ("COMPLETED".equals(status) || "CONFLICT".equals(status) || "FAILED".equals(status));
    }

    private RunChannel selectOpenOrNew(Long id, RunChannel existing) {
        if (existing == null) {
            return new RunChannel(id);
        }
        synchronized (existing.stateLock) {
            return existing.closed ? new RunChannel(id) : existing;
        }
    }

    private boolean hasHeartbeat() {
        return !heartbeatInterval.isZero() && !heartbeatInterval.isNegative();
    }

    private void releaseChannel(long runId, RunChannel channel) {
        channel.subscribers.decrementAndGet();
        channels.computeIfPresent(runId, (id, existing) -> {
            if (existing != channel) {
                return existing;
            }
            synchronized (channel.stateLock) {
                if (channel.isIdleAndEmptyLocked()) {
                    channel.closed = true;
                    return null;
                }
                return channel;
            }
        });
    }

    private void emitIfSubscribed(long runId, String eventName, String jsonPayload) {
        RunChannel channel = channels.get(runId);
        if (channel == null || channel.subscribers.get() <= 0) {
            return;
        }
        synchronized (channel.emitLock) {
            if (!channel.closed && channel.subscribers.get() > 0) {
                channel.emitLocked(eventName, jsonPayload);
            }
        }
    }

    /** 若处于活跃事务中则延后至 afterCommit 执行；异常一律吞掉并记录 WARN */
    private void runAfterCommit(String eventName, long runId, Runnable action) {
        try {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        executeSafely(eventName, runId, action);
                    }
                });
            } else {
                executeSafely(eventName, runId, action);
            }
        } catch (Exception e) {
            log.warn("注册 run={} {} 事务后推送失败，已忽略: {}", runId, eventName, e.getMessage(), e);
        }
    }

    private void executeSafely(String eventName, long runId, Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.warn("执行 run={} {} 事件推送失败，已忽略: {}", runId, eventName, e.getMessage(), e);
        }
    }

    private static long parseSeq(String id) {
        if (id == null) {
            return -1L;
        }
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    /** 单个 run 的多播通道与在途章节缓冲 */
    private static final class RunChannel {
        private final long runId;
        private final Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().directBestEffort();
        private final AtomicLong seq = new AtomicLong(0);
        private final AtomicInteger subscribers = new AtomicInteger(0);
        private final Object stateLock = new Object();
        private final Object emitLock = new Object();
        private final Map<String, ChapterBuffer> liveBuffers = new LinkedHashMap<>();
        private volatile boolean closed;

        private RunChannel(long runId) {
            this.runId = runId;
        }

        private void updateStageLocked(String chapterKey, int ordinal, String stage, String status, int round) {
            ChapterBuffer buffer = liveBuffers.computeIfAbsent(chapterKey, key -> new ChapterBuffer(key, ordinal));
            buffer.updateStage(ordinal, stage, status, round);
        }

        private void appendDeltaLocked(String chapterKey, int ordinal, String text, boolean reset) {
            ChapterBuffer buffer = liveBuffers.computeIfAbsent(chapterKey, key -> new ChapterBuffer(key, ordinal));
            buffer.appendDelta(ordinal, text, reset);
        }

        private void removeBufferLocked(String chapterKey) {
            liveBuffers.remove(chapterKey);
        }

        private boolean isIdleAndEmptyLocked() {
            return subscribers.get() <= 0 && liveBuffers.isEmpty();
        }

        private List<ChapterSnapshot> snapshotChapters() {
            synchronized (stateLock) {
                return liveBuffers.values().stream()
                        .map(ChapterBuffer::toSnapshot)
                        .sorted(Comparator.comparingInt(ChapterSnapshot::ordinal)
                                .thenComparing(ChapterSnapshot::chapterKey, Comparator.nullsLast(String::compareTo)))
                        .toList();
            }
        }

        private void emitLocked(String eventName, String jsonPayload) {
            ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                    .id(Long.toString(seq.incrementAndGet()))
                    .event(eventName)
                    .data(jsonPayload)
                    .build();
            Sinks.EmitResult result = sink.tryEmitNext(sse);
            if (result.isFailure() && result != Sinks.EmitResult.FAIL_ZERO_SUBSCRIBER) {
                log.debug("run={} event={} SSE 推送未完全送达: {}", runId, eventName, result);
            }
        }
    }

    /** 单章在途流缓冲（保存当前阶段与最多 {@link #MAX_BUFFER_CHARS} 字符的实时文本） */
    private static final class ChapterBuffer {
        private final String chapterKey;
        private int ordinal;
        private String stage;
        private String status;
        private int round;
        private final StringBuilder text = new StringBuilder();

        private ChapterBuffer(String chapterKey, int ordinal) {
            this.chapterKey = chapterKey;
            this.ordinal = ordinal;
        }

        private void updateStage(int ordinal, String stage, String status, int round) {
            if (ordinal > 0) {
                this.ordinal = ordinal;
            }
            this.stage = stage;
            this.status = status;
            this.round = round;
        }

        private void appendDelta(int ordinal, String chunk, boolean reset) {
            if (ordinal > 0) {
                this.ordinal = ordinal;
            }
            if (reset) {
                this.text.setLength(0);
            }
            if (chunk != null && !chunk.isEmpty()) {
                this.text.append(chunk);
                if (this.text.length() > MAX_BUFFER_CHARS) {
                    int excess = this.text.length() - MAX_BUFFER_CHARS;
                    if (excess < this.text.length() && Character.isLowSurrogate(this.text.charAt(excess))) {
                        excess++;
                    }
                    this.text.delete(0, excess);
                }
            }
        }

        private ChapterSnapshot toSnapshot() {
            String current = text.toString();
            return new ChapterSnapshot(
                    chapterKey,
                    ordinal,
                    stage,
                    status,
                    round,
                    current,
                    ChapterText.countWords(current)
            );
        }
    }
}
