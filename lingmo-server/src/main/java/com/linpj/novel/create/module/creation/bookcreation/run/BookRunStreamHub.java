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
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 整书创作 run 级多播 SSE 流枢纽。
 *
 * <p>为每个存在活跃订阅或在途文本缓冲的 {@code runId} 维护独立多播通道，
 * 支持订阅首帧下发在途章节快照、多订阅者共享实时流、20 秒心跳保活与空通道自动回收。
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
     * <p>新订阅建立时立即收到一帧 {@code snapshot}（含所有在途章节的最新文本与字数），
     * 随后持续接收实时事件及周期性 {@code ping} 心跳注释帧。
     */
    public Flux<ServerSentEvent<String>> subscribe(long runId) {
        return Flux.defer(() -> {
            RunChannel channel = channels.compute(runId, (id, existing) -> {
                RunChannel ch = existing != null ? existing : new RunChannel(id);
                ch.subscribers.incrementAndGet();
                return ch;
            });
            ServerSentEvent<String> snapshot = channel.buildSnapshotEvent();
            Flux<ServerSentEvent<String>> live = channel.sink.asFlux();
            Flux<ServerSentEvent<String>> stream = hasHeartbeat()
                    ? Flux.merge(live, Flux.interval(heartbeatInterval)
                            .map(tick -> ServerSentEvent.<String>builder().comment("ping").build()))
                    : live;
            return Flux.concat(Mono.just(snapshot), stream)
                    .doFinally(signal -> releaseChannel(runId, channel));
        });
    }

    /** 当前活跃通道数（供单元测试断言回收行为） */
    int activeChannelCount() {
        return channels.size();
    }

    @Override
    public void publishStage(long runId, String chapterKey, int ordinal, String stage, String status, int round) {
        try {
            StagePayload payload = new StagePayload(runId, chapterKey, ordinal, stage, status, round, now());
            if (chapterKey == null) {
                emitIfSubscribed(runId, BookRunStreamEvent.STAGE, payload);
                return;
            }
            RunChannel channel = channels.compute(runId, (id, existing) -> {
                RunChannel ch = existing != null ? existing : new RunChannel(id);
                ch.updateStage(chapterKey, ordinal, stage, status, round);
                return ch;
            });
            channel.emit(BookRunStreamEvent.STAGE, payload);
        } catch (Exception e) {
            log.warn("发布 run={} chapter={} stage 事件失败，已忽略: {}", runId, chapterKey, e.getMessage(), e);
        }
    }

    @Override
    public void publishDelta(long runId, String chapterKey, int ordinal, String text, boolean reset) {
        try {
            String safeText = text == null ? "" : text;
            if (chapterKey == null) {
                if (!safeText.isEmpty() || reset) {
                    emitIfSubscribed(runId, BookRunStreamEvent.DELTA,
                            new DeltaPayload(runId, null, ordinal, safeText, reset, now()));
                }
                return;
            }
            RunChannel channel = channels.compute(runId, (id, existing) -> {
                RunChannel ch = existing != null ? existing : new RunChannel(id);
                ch.appendDelta(chapterKey, ordinal, safeText, reset);
                return ch;
            });
            if (!safeText.isEmpty() || reset) {
                DeltaPayload payload = new DeltaPayload(runId, chapterKey, ordinal, safeText, reset, now());
                channel.emit(BookRunStreamEvent.DELTA, payload);
            }
        } catch (Exception e) {
            log.warn("发布 run={} chapter={} delta 事件失败，已忽略: {}", runId, chapterKey, e.getMessage(), e);
        }
    }

    @Override
    public void publishConflict(long runId, String chapterKey, int ordinal, String summary, int issueCount) {
        runAfterCommit("conflict", runId, () -> emitIfSubscribed(
                runId,
                BookRunStreamEvent.CONFLICT,
                new ConflictPayload(runId, chapterKey, ordinal, summary, issueCount, now())));
    }

    @Override
    public void publishTodo(long runId, String kind, String id, String summary) {
        runAfterCommit("todo", runId, () -> emitIfSubscribed(
                runId,
                BookRunStreamEvent.TODO,
                new TodoPayload(runId, kind, id, summary, now())));
    }

    @Override
    public void publishChapterDone(long runId, String chapterKey, int ordinal, String status,
                                   Long candidateId, int actualWords) {
        runAfterCommit("chapter_done", runId, () -> {
            RunChannel channel = channels.computeIfPresent(runId, (id, existing) -> {
                if (chapterKey != null) {
                    existing.removeBuffer(chapterKey);
                }
                return existing.isIdleAndEmpty() ? null : existing;
            });
            if (channel != null && channel.subscribers.get() > 0) {
                ChapterDonePayload payload = new ChapterDonePayload(
                        runId, chapterKey, ordinal, status, candidateId, actualWords, now());
                channel.emit(BookRunStreamEvent.CHAPTER_DONE, payload);
            }
        });
    }

    @Override
    public void publishRunStatus(long runId, String status, String waitingReason) {
        runAfterCommit("run_status", runId, () -> emitIfSubscribed(
                runId,
                BookRunStreamEvent.RUN_STATUS,
                new RunStatusPayload(runId, status, waitingReason, now())));
    }

    @Override
    public void clearChapterBuffer(long runId, String chapterKey) {
        try {
            if (chapterKey == null) {
                return;
            }
            channels.computeIfPresent(runId, (id, existing) -> {
                existing.removeBuffer(chapterKey);
                return existing.isIdleAndEmpty() ? null : existing;
            });
        } catch (Exception e) {
            log.warn("清理 run={} chapter={} 在途缓冲失败，已忽略: {}", runId, chapterKey, e.getMessage(), e);
        }
    }

    private boolean hasHeartbeat() {
        return !heartbeatInterval.isZero() && !heartbeatInterval.isNegative();
    }

    private void releaseChannel(long runId, RunChannel channel) {
        channel.subscribers.decrementAndGet();
        channels.computeIfPresent(runId, (id, existing) ->
                existing == channel && existing.isIdleAndEmpty() ? null : existing);
    }

    private void emitIfSubscribed(long runId, String eventName, Object payload) {
        RunChannel channel = channels.get(runId);
        if (channel != null && channel.subscribers.get() > 0) {
            channel.emit(eventName, payload);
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

    private static long now() {
        return System.currentTimeMillis();
    }

    /** 单个 run 的多播通道与在途章节缓冲 */
    private static final class RunChannel {
        private final long runId;
        private final Sinks.Many<ServerSentEvent<String>> sink = Sinks.many().multicast().directBestEffort();
        private final AtomicLong seq = new AtomicLong(0);
        private final AtomicInteger subscribers = new AtomicInteger(0);
        private final Map<String, ChapterBuffer> liveBuffers = new LinkedHashMap<>();

        private RunChannel(long runId) {
            this.runId = runId;
        }

        private synchronized void updateStage(String chapterKey, int ordinal, String stage, String status, int round) {
            ChapterBuffer buffer = liveBuffers.computeIfAbsent(chapterKey, key -> new ChapterBuffer(key, ordinal));
            buffer.updateStage(ordinal, stage, status, round);
        }

        private synchronized void appendDelta(String chapterKey, int ordinal, String text, boolean reset) {
            ChapterBuffer buffer = liveBuffers.computeIfAbsent(chapterKey, key -> new ChapterBuffer(key, ordinal));
            buffer.appendDelta(ordinal, text, reset);
        }

        private synchronized void removeBuffer(String chapterKey) {
            liveBuffers.remove(chapterKey);
        }

        private synchronized boolean isIdleAndEmpty() {
            return subscribers.get() <= 0 && liveBuffers.isEmpty();
        }

        private synchronized ServerSentEvent<String> buildSnapshotEvent() {
            List<ChapterSnapshot> chapters = liveBuffers.values().stream()
                    .map(ChapterBuffer::toSnapshot)
                    .sorted(Comparator.comparingInt(ChapterSnapshot::ordinal)
                            .thenComparing(ChapterSnapshot::chapterKey, Comparator.nullsLast(String::compareTo)))
                    .toList();
            SnapshotPayload payload = new SnapshotPayload(runId, chapters, now());
            return ServerSentEvent.<String>builder()
                    .id(Long.toString(seq.incrementAndGet()))
                    .event(BookRunStreamEvent.SNAPSHOT)
                    .data(JsonUtil.toJson(payload))
                    .build();
        }

        private synchronized void emit(String eventName, Object payload) {
            ServerSentEvent<String> sse = ServerSentEvent.<String>builder()
                    .id(Long.toString(seq.incrementAndGet()))
                    .event(eventName)
                    .data(JsonUtil.toJson(payload))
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
