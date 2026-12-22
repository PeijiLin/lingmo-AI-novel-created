package com.linpj.novel.create.common.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DEF-01 实例自检探针：纯 JVM 内存态指标（不触 DB），无 DataSource 时也要能给出结构化结果。
 */
class HealthDiagnosticsControllerTest {

    @Test
    @SuppressWarnings("unchecked")
    void diagnosticsReturnsJvmAndPoolSectionsWithoutDataSource() {
        ObjectProvider<javax.sql.DataSource> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        var controller = new HealthDiagnosticsController(provider);

        Map<String, Object> result = controller.diagnostics();

        assertNotNull(result.get("timestamp"));
        assertNotNull(result.get("uptimeMs"));
        Map<String, Object> threads = (Map<String, Object>) result.get("threads");
        assertTrue(((Number) threads.get("total")).intValue() > 0);
        assertEquals(0, ((Number) threads.get("deadlocked")).intValue());
        Map<String, Object> hikari = (Map<String, Object>) result.get("hikari");
        assertFalse((Boolean) hikari.get("available"));
    }
}
