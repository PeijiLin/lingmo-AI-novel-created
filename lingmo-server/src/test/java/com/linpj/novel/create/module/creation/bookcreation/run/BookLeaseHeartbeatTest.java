package com.linpj.novel.create.module.creation.bookcreation.run;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class BookLeaseHeartbeatTest {
    @Test
    void renewsDuringTheModelCallAndStopsAfterLeaseLoss() {
        var scheduler = mock(ScheduledExecutorService.class);
        var future = mock(ScheduledFuture.class);
        doReturn(future).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS));
        var heartbeat = new BookLeaseHeartbeat(scheduler);
        Runnable renew = mock(Runnable.class);
        var lost = new BookLeaseLost();
        doNothing().doNothing().doThrow(lost).when(renew).run();

        try (var watch = heartbeat.start(renew)) {
            var tick = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).scheduleWithFixedDelay(tick.capture(), eq(15L), eq(15L), eq(TimeUnit.SECONDS));
            tick.getValue().run();
            watch.check();
            tick.getValue().run();
            assertSame(lost, assertThrows(BookLeaseLost.class, watch::check));
            tick.getValue().run();
        }
        verify(renew, times(3)).run();
        verify(future).cancel(false);
    }

    @Test
    void configuredThreadCountWithMinimumClamp() throws Exception {
        // 反射读池大小：心跳池须按配置放大（默认 8），且不小于 2（防误配 1 线程互相饿死）
        assertEquals(16, poolSize(new BookLeaseHeartbeat(16)));
        assertEquals(2, poolSize(new BookLeaseHeartbeat(1)));
    }

    /** 取心跳调度器核心池大小 */
    private int poolSize(BookLeaseHeartbeat heartbeat) throws Exception {
        var field = BookLeaseHeartbeat.class.getDeclaredField("scheduler");
        field.setAccessible(true);
        var scheduler = (java.util.concurrent.ScheduledThreadPoolExecutor) field.get(heartbeat);
        int size = scheduler.getCorePoolSize();
        scheduler.shutdownNow();
        return size;
    }
}
