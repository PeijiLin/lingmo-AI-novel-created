package com.linpj.novel.create.module.worldstate.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 任务级上下文快照：单飞加载 + 嵌套加载器安全（不能依赖 CHM computeIfAbsent，
 * 同桶嵌套会抛 Recursive update）。
 */
class TaskContextSnapshotTest {

    @Test
    void nestedLoaderOnSameBinDoesNotThrowRecursiveUpdate() {
        TaskContextSnapshot snapshot = new TaskContextSnapshot();
        // 这两个 key 在 CHM 初始 16 桶下落在同一桶：若用 computeIfAbsent 嵌套加载会触发 Recursive update
        String outer = snapshot.get("wiki:false:7",
                () -> "outer-" + snapshot.getTyped("cards:7", () -> "inner"));

        assertEquals("outer-inner", outer);
        assertEquals("inner", snapshot.getTyped("cards:7", () -> "should-not-reload"));
        assertEquals(2, snapshot.size());
    }

    @Test
    void loadsOnceAndCachesNullViaSentinel() {
        TaskContextSnapshot snapshot = new TaskContextSnapshot();
        AtomicInteger calls = new AtomicInteger();

        assertNull(snapshot.get("missing", () -> {
            calls.incrementAndGet();
            return null;
        }));
        assertNull(snapshot.get("missing", () -> {
            calls.incrementAndGet();
            return "reloaded";
        }));
        assertEquals(1, calls.get(), "null 结果同样固化，不重复加载");
    }

    @Test
    void loaderFailureIsNotCachedAndCanRetry() {
        TaskContextSnapshot snapshot = new TaskContextSnapshot();
        AtomicInteger calls = new AtomicInteger();
        try {
            snapshot.get("flaky", () -> {
                calls.incrementAndGet();
                throw new IllegalStateException("db down");
            });
        } catch (IllegalStateException ignored) {
            // expected
        }
        assertEquals("ok", snapshot.get("flaky", () -> {
            calls.incrementAndGet();
            return "ok";
        }));
        assertEquals(2, calls.get());
    }
}