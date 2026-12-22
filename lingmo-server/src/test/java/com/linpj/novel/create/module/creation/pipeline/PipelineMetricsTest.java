package com.linpj.novel.create.module.creation.pipeline;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** 流水线指标：按 mode/outcome 记录耗时与次数；无注册表（单测/离线装配）时静默无操作。 */
class PipelineMetricsTest {

    @Test
    void recordsDurationAndCountByModeAndOutcome() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        PipelineMetrics metrics = new PipelineMetrics(registry);

        metrics.recordExecute("FAST", 120, true);
        metrics.recordExecute("FAST", 30, false);
        metrics.recordExecute("PRECISE", 900, true);

        Timer fastSuccess = registry.find("pipeline.execute.duration")
                .tag("mode", "FAST").tag("outcome", "success").timer();
        assertNotNull(fastSuccess);
        assertEquals(1, fastSuccess.count());
        assertEquals(120, fastSuccess.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS));

        Timer fastFailure = registry.find("pipeline.execute.duration")
                .tag("mode", "FAST").tag("outcome", "failure").timer();
        assertNotNull(fastFailure);
        assertEquals(1, fastFailure.count());

        Timer preciseSuccess = registry.find("pipeline.execute.duration")
                .tag("mode", "PRECISE").tag("outcome", "success").timer();
        assertNotNull(preciseSuccess);
        assertEquals(900, preciseSuccess.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS));
    }

    @Test
    void noopWhenRegistryAbsent() {
        PipelineMetrics metrics = new PipelineMetrics(null);
        assertDoesNotThrow(() -> metrics.recordExecute("FAST", 10, true));
        assertDoesNotThrow(() -> metrics.recordExecute(null, 10, false));
    }
}
