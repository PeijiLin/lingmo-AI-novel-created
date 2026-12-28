package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.creation.mapper.BookCreationRecoveryMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

/**
 * 整书创作周期性恢复（10s）：重投可认领任务、收割过期取消、唤醒停滞 run、标记孤儿模型调用。
 *
 * <p>逐项隔离（Task 9）：不再整轮单事务——任一任务 requeue/收割/唤醒抛错只记日志跳过该项，
 * 其余项与后续阶段照常执行。整轮单事务下单个毒任务会回滚整批并每 10s 重复饿死全部恢复；
 * 逐项提交后失败项留在可认领集合中下轮重试（at-least-once，消费侧幂等兜底）。
 *
 * <p>注意：逐项隔离 ≠ 无事务。outbox/唤醒内部以 {@code Propagation.MANDATORY} 要求外层事务，
 * 因此每一项必须各自包在独立事务里提交（{@link TransactionOperations}），既保证 outbox 落库与
 * 状态更新原子生效，又避免单个毒任务把整轮回滚掉。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationRecovery {
    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(BookCreationRecovery.class);

    /** 映射器 */
    private final BookCreationRecoveryMapper mapper;
    /** 执行 */
    private final BookCreationExecution execution;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 调用 */
    private final BookModelCallMapper calls;
    /** Transaction操作类 */
    private final TransactionOperations transactions;

    public BookCreationRecovery(BookCreationRecoveryMapper mapper, BookCreationExecution execution, BookRunWakeup wakeup,
                                BookModelCallMapper calls, TransactionOperations transactions) {
        this.mapper = mapper;
        this.execution = execution;
        this.wakeup = wakeup;
        this.calls = calls;
        this.transactions = transactions;
    }

    /** 恢复 */
    @Scheduled(fixedDelay = 10_000)
    public void recover() {
        for (var task : nullToEmpty(mapper.claimable())) {
            try {
                transactions.executeWithoutResult(tx ->
                        execution.requeue(task.id(), CreationTaskKind.valueOf(task.kind())));
            } catch (RuntimeException e) {
                log.warn("恢复重投失败，跳过该任务待下轮重试: taskId={}, kind={}, error={}",
                        task.id(), task.kind(), e.getMessage());
            }
        }
        for (var task : nullToEmpty(mapper.cancelledExpired())) {
            try {
                transactions.executeWithoutResult(tx -> {
                    if (mapper.abandonCancelled(task.id(), task.generation()) == 1) {
                        wakeup.afterChild(task.runId(), task.id());
                    }
                });
            } catch (RuntimeException e) {
                log.warn("取消过期任务收割失败，跳过该任务: taskId={}, error={}", task.id(), e.getMessage());
            }
        }
        for (var run : nullToEmpty(mapper.stalledRuns())) {
            try {
                transactions.executeWithoutResult(tx -> wakeup.retryTransition(run.id(), run.version()));
            } catch (RuntimeException e) {
                log.warn("停滞 run 唤醒失败，跳过该 run: runId={}, error={}", run.id(), e.getMessage());
            }
        }
        try {
            transactions.executeWithoutResult(tx -> calls.markOrphaned());
        } catch (RuntimeException e) {
            log.warn("孤儿模型调用标记失败（下轮重试）: error={}", e.getMessage());
        }
    }

    /** 空空 */
    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
