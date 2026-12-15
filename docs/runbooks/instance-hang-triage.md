# 实例整体挂起排障手册（DEF-01）

事件：2026-12-15 全流程测试中，后端实例（PID 27040）出现 `/api/**` 整体挂起 >60s：
浏览器登录/注册转圈、独立请求 `GET /api/book/category/list` 与 `/api/health` 60s 超时无响应，
根路径 `/` 却秒回 404；线程转储中无 DispatcherServlet 处理帧、10 个 Tomcat 工作线程空闲；
DB(5432)/Redis(6379) 端口可达；重启同 jar 后恢复（health 200）。

> 现场证据：`docs/test-reports/2026-12-15/`（截图 AUTH-02/03、T0-01；当时的线程转储未落盘，
> 下次复现须先抓转储再重启）。结论：根因未闭环，按本手册步骤收集后再定位。

## 现在已具备的观测能力

1. **实例自检探针** `GET /api/health/diagnostics`（匿名、不触 DB/Redis，秒回设计）：
   - `threads.total/daemon/peak/deadlocked`——JVM 线程态与死锁数；
   - `hikari.activeConnections/idleConnections/totalConnections/threadsAwaitingConnection`
     ——连接池水位（非 Hikari 数据源时 `available=false`）。
   - 挂起时若探针**秒回但 threadsAwaitingConnection 很高** → 连接池耗尽；
     若探针**也挂起** → 问题在 Tomcat/过滤器层之前（连接器、线程池排队），配合 jstack。
2. **慢请求日志**：请求完成耗时超过 `novel.pipeline.slow-request-warn-ms`（默认 10s，0=关）
   时落 WARN（`慢请求: METHOD /uri 耗时=Nms`，带全局 traceId）。
3. 既有 actuator：`/actuator/health`（详情不下发）、`/actuator/info`。

## 复现时的收集步骤（顺序执行，不要先重启）

1. `curl -m 5 http://localhost:8088/api/health/diagnostics` —— 判定探针是否存活并记录指标。
2. `jstack <pid> > jstack-1.txt`（间隔 10s 再抓一次 `jstack-2.txt`，对比变化）。
3. `netstat -ano | findstr <pid>` —— 确认监听与 ESTABLISHED 连接数。
4. 保留挂起窗口内的应用日志（含 traceId pattern）与启动命令行。
5. 若确诊需要，`jcmd <pid> VM.command_line`、`jcmd <pid> Thread.print` 备份。
6. 再考虑重启恢复服务；把以上材料附到本文件末尾。

## 排查方向（按可能性）

- **Hikari 连接池耗尽/泄漏**：diagnostics 中 awaiting 高 + jstack 中大量线程
  `WAITING on HikariPool.getConnection`。核对长事务（整书冻结/结算路径曾有先例）。
- **Tomcat 连接器/线程池排队**：探针也挂起 + 工作线程空闲 → 请求未进 Servlet 链，
  查连接器配置、Filter 链（新加的 Filter 是否可能阻塞）、以及是否有人改过端口/守护方式。
- **Kafka 消费线程拖死容器**：jstack 中 Kafka consumer 长期持有某个共享锁。
- **Redisson/Redis 阻塞**：登录路径大量线程 WAITING 在 Redisson 锁上。

## 待办

- [ ] 下次复现按上述步骤收集后，在本文件补「现场记录」一节并闭环根因。
- [ ] 评估把 hikari/tomcat 指标接入 Prometheus（当前按审计基线暂不暴露 metrics 端点）。
