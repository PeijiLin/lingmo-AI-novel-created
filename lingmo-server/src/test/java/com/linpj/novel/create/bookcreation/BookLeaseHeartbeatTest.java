package com.linpj.novel.create.bookcreation;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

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
}
