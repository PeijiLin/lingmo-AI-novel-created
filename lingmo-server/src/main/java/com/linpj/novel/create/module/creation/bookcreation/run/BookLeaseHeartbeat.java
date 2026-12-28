package com.linpj.novel.create.module.creation.bookcreation.run;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 整书任务租约心跳：周期续约并把续约失败留存给 Watch.check() 在安全点抛出。 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookLeaseHeartbeat {
    /** 调度器 */
    private final ScheduledExecutorService scheduler;

    /** 按配置建心跳池（默认 8 线程，最小钳 2）：池太小且续约慢时会互相饿死致租约过期 */
    @Autowired
    public BookLeaseHeartbeat(@Value("${novel.book-creation.heartbeat-threads:8}") int threads) {
        this(createScheduler(Math.max(2, threads)));
    }

    /** 测试构造：注入既有调度器桩 */
    BookLeaseHeartbeat(ScheduledExecutorService scheduler) {
        this.scheduler = scheduler;
    }

    /** 建固定大小的心跳调度池（守护线程，线程名前缀不变） */
    private static ScheduledExecutorService createScheduler(int threads) {
        var executor = new ScheduledThreadPoolExecutor(threads, runnable -> {
            var thread = new Thread(runnable, "book-creation-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /** 开始 */
    public Watch start(Runnable renew) {
        renew.run();
        var failure = new AtomicReference<RuntimeException>();
        var future = scheduler.scheduleWithFixedDelay(() -> {
            if (failure.get() == null) {
                try {
                    renew.run();
                } catch (RuntimeException e) {
                    failure.set(e);
                }
            }
        }, 15, 15, TimeUnit.SECONDS);
        return new Watch(future, failure);
    }

    /** 停止 */
    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    /** 监听类 */
    public static final class Watch implements AutoCloseable {
        /** 已调度Future类 */
        private final ScheduledFuture<?> future;
        /** 失败 */
        private final AtomicReference<RuntimeException> failure;

        private Watch(ScheduledFuture<?> future, AtomicReference<RuntimeException> failure) {
            this.future = future;
            this.failure = failure;
        }

        /** 检查 */
        public void check() {
            var error = failure.get();
            if (error != null) {
                throw error;
            }
        }

        @Override
        public void close() {
            future.cancel(false);
        }
    }
}
