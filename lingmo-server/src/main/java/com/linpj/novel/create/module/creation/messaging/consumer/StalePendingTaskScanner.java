package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.pojo.CreationTask;
import com.linpj.novel.create.module.creation.pipeline.model.AsyncCreationTaskMessage;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * 过期 PENDING 任务扫描重投（旧异步链路的最终自愈网）：
 * 提交时 Kafka 发送失败、或进程死在状态翻转与发送之间时，任务会永久停在 PENDING，
 * 接口层面却已把 taskId 交给了用户。此扫描每分钟重投创建 2 分钟以上的 PENDING 任务。
 *
 * <p>多实例并发扫描会重复发送同一任务，但消费者侧 PENDING→RUNNING CAS 保证只执行一次
 * （其余副本按重复投递丢弃），故这里不需要抢占认领——发送本身幂等安全。
 * 它同时兜住启动恢复「先翻 PENDING 后发送」之间崩溃的窗口。
 */
@Component
public class StalePendingTaskScanner {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(StalePendingTaskScanner.class);

    /** 任务创建超过此时长仍为 PENDING 才视为发送丢失（正常队列积压不受影响） */
    static final long STALE_AFTER_MS = 2 * 60_000L;
    /** MAXROUND */
    private static final int MAX_PER_ROUND = 50;

    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 创建事件生产者 */
    private final CreationEventProducer creationEventProducer;

    public StalePendingTaskScanner(CreationTaskService creationTaskService,
                                   CreationEventProducer creationEventProducer) {
        this.creationTaskService = creationTaskService;
        this.creationEventProducer = creationEventProducer;
    }

    /** resendStale待处理任务 */
    @Scheduled(fixedDelay = 60_000)
    public void resendStalePendingTasks() {
        Date cutoff = new Date(System.currentTimeMillis() - STALE_AFTER_MS);
        List<CreationTask> stale;
        try {
            stale = creationTaskService.lambdaQuery()
                    .eq(CreationTask::getStatus, "PENDING")
                    .eq(CreationTask::getTaskKind, CreationTaskKind.LEGACY_CHAPTER)
                    .lt(CreationTask::getCreatedAt, cutoff)
                    .orderByAsc(CreationTask::getCreatedAt)
                    .last("LIMIT " + MAX_PER_ROUND)
                    .list();
        } catch (Exception e) {
            log.warn("过期 PENDING 扫描失败（下轮再试）: {}", e.getMessage());
            return;
        }
        if (stale == null || stale.isEmpty()) {
            return;
        }
        for (CreationTask task : stale) {
            try {
                AsyncCreationTaskMessage message = JsonUtil.fromJson(
                        JsonUtil.toJson(task.getParams()), AsyncCreationTaskMessage.class);
                if (message == null) {
                    continue;
                }
                message.setTaskId(task.getId());
                creationEventProducer.sendCreationTask(message);
                log.warn("过期 PENDING 任务扫描重投: taskId={}", task.getId());
            } catch (Exception e) {
                // 参数损坏等确定性问题：跳过本条等下轮（日志留痕，不中断整批）
                log.error("过期 PENDING 任务重投失败，跳过本轮: taskId={}", task.getId(), e);
            }
        }
    }
}
