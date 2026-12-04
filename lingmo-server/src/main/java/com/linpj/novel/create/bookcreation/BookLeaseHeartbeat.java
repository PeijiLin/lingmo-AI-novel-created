package com.linpj.novel.create.bookcreation;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookLeaseHeartbeat {
    private final ScheduledExecutorService scheduler;

    @Autowired
    public BookLeaseHeartbeat() {
        this(createScheduler());
    }

    BookLeaseHeartbeat(ScheduledExecutorService scheduler) {
        this.scheduler = scheduler;
    }

    private static ScheduledExecutorService createScheduler() {
        var executor = new ScheduledThreadPoolExecutor(2, runnable -> {
            var thread = new Thread(runnable, "book-creation-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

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

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    public static final class Watch implements AutoCloseable {
        private final ScheduledFuture<?> future;
        private final AtomicReference<RuntimeException> failure;

        private Watch(ScheduledFuture<?> future, AtomicReference<RuntimeException> failure) {
            this.future = future;
            this.failure = failure;
        }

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
