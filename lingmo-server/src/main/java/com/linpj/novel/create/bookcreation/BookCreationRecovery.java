package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookCreationRecoveryMapper;
import com.linpj.novel.create.mapper.novel.BookModelCallMapper;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 整书创作周期性恢复（10s）：重投可认领任务、收割过期取消、唤醒停滞 run、标记孤儿模型调用。
 *
 * <p>逐项隔离（Task 9）：不再整轮单事务——任一任务 requeue/收割/唤醒抛错只记日志跳过该项，
 * 其余项与后续阶段照常执行。整轮单事务下单个毒任务会回滚整批并每 10s 重复饿死全部恢复；
 * 逐项提交后失败项留在可认领集合中下轮重试（at-least-once，消费侧幂等兜底）。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationRecovery {
    private static final Logger log = LoggerFactory.getLogger(BookCreationRecovery.class);

    private final BookCreationRecoveryMapper mapper;
    private final BookCreationExecution execution;
    private final BookRunWakeup wakeup;
    private final BookModelCallMapper calls;

    public BookCreationRecovery(BookCreationRecoveryMapper mapper, BookCreationExecution execution, BookRunWakeup wakeup,
                                BookModelCallMapper calls) {
        this.mapper = mapper;
        this.execution = execution;
        this.wakeup = wakeup;
        this.calls = calls;
    }

    @Scheduled(fixedDelay = 10_000)
    public void recover() {
        for (var task : nullToEmpty(mapper.claimable())) {
            try {
                execution.requeue(task.id(), CreationTaskKind.valueOf(task.kind()));
            } catch (RuntimeException e) {
                log.warn("恢复重投失败，跳过该任务待下轮重试: taskId={}, kind={}, error={}",
                        task.id(), task.kind(), e.getMessage());
            }
        }
        for (var task : nullToEmpty(mapper.cancelledExpired())) {
            try {
                if (mapper.abandonCancelled(task.id(), task.generation()) == 1) {
                    wakeup.afterChild(task.runId(), task.id());
                }
            } catch (RuntimeException e) {
                log.warn("取消过期任务收割失败，跳过该任务: taskId={}, error={}", task.id(), e.getMessage());
            }
        }
        for (var run : nullToEmpty(mapper.stalledRuns())) {
            try {
                wakeup.retryTransition(run.id(), run.version());
            } catch (RuntimeException e) {
                log.warn("停滞 run 唤醒失败，跳过该 run: runId={}, error={}", run.id(), e.getMessage());
            }
        }
        try {
            calls.markOrphaned();
        } catch (RuntimeException e) {
            log.warn("孤儿模型调用标记失败（下轮重试）: error={}", e.getMessage());
        }
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
