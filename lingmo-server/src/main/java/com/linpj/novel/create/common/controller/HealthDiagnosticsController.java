package com.linpj.novel.create.common.controller;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 实例自检探针（DEF-01，2026-12-15 测试：后端实例整体挂起 >60s 无响应）。
 *
 * <p>设计约束：只读 JVM 内存态指标，不触 DB/Redis/网络——挂起发生时它仍应秒回，
 * 用「探针活着但指标异常」把问题定位到连接池/线程层，而不是业务层。
 * 匿名可达（已加入鉴权白名单），不下发任何业务数据；生产可经网关收敛暴露面。
 * 配套排障手册：{@code docs/runbooks/instance-hang-triage.md}。
 */
@RestController
@RequestMapping("/health")
public class HealthDiagnosticsController {

    /** 数据来源 */
    private final DataSource dataSource;

    public HealthDiagnosticsController(ObjectProvider<DataSource> dataSource) {
        this.dataSource = dataSource == null ? null : dataSource.getIfAvailable();
    }

    /** diagnostics */
    @GetMapping("/diagnostics")
    public Map<String, Object> diagnostics() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("timestamp", System.currentTimeMillis());
        result.put("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());

        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        Map<String, Object> threadSection = new LinkedHashMap<>();
        threadSection.put("total", threads.getThreadCount());
        threadSection.put("daemon", threads.getDaemonThreadCount());
        threadSection.put("peak", threads.getPeakThreadCount());
        long[] deadlocked = threads.findDeadlockedThreads();
        threadSection.put("deadlocked", deadlocked == null ? 0 : deadlocked.length);
        result.put("threads", threadSection);

        Map<String, Object> poolSection = new LinkedHashMap<>();
        if (dataSource instanceof HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
            HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
            poolSection.put("activeConnections", pool.getActiveConnections());
            poolSection.put("idleConnections", pool.getIdleConnections());
            poolSection.put("totalConnections", pool.getTotalConnections());
            poolSection.put("threadsAwaitingConnection", pool.getThreadsAwaitingConnection());
        } else {
            poolSection.put("available", false);
        }
        result.put("hikari", poolSection);
        return result;
    }
}
