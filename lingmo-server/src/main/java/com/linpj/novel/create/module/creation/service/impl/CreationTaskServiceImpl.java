package com.linpj.novel.create.module.creation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.linpj.novel.create.module.creation.mapper.CreationTaskMapper;
import com.linpj.novel.create.module.creation.pojo.CreationTask;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.common.utils.JsonUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 创作任务服务实现（统计埋点：每阶段 token 用量、耗时，为成本面板打底）
 *
 * @author HL
 */
@Slf4j
@Service
public class CreationTaskServiceImpl extends ServiceImpl<CreationTaskMapper, CreationTask>
        implements CreationTaskService {

    @Override
    public Long createRunningTask(Long bookId, Long chapterId, String mode, Object params) {
        CreationTask task = new CreationTask();
        task.setBookId(bookId);
        task.setChapterId(chapterId);
        task.setMode(mode);
        task.setStatus("RUNNING");
        task.setDegraded(false);
        task.setTotalTokens(0);
        task.setParams(params);
        save(task);
        return task.getId();
    }

    @Override
    public Long createPendingTask(Long bookId, Long chapterId, String mode, Object params) {
        CreationTask task = new CreationTask();
        task.setBookId(bookId);
        task.setChapterId(chapterId);
        task.setMode(mode);
        task.setStatus("PENDING");
        task.setDegraded(false);
        task.setTotalTokens(0);
        task.setParams(params);
        save(task);
        return task.getId();
    }

    @Override
    public boolean markRunningIfPending(Long taskId) {
        // 原子 CAS：仅 PENDING 状态可推进为 RUNNING，重复投递/多实例并发下只成功一次
        return this.update(new LambdaUpdateWrapper<CreationTask>()
                .eq(CreationTask::getId, taskId)
                .eq(CreationTask::getStatus, "PENDING")
                .eq(CreationTask::getTaskKind, CreationTaskKind.LEGACY_CHAPTER)
                .set(CreationTask::getStatus, "RUNNING"));
    }

    @Override
    public void completeTask(Long taskId, boolean degraded, Integer totalTokens, Long elapsedMs,
                             PipelineFinalResult result) {
        if (baseMapper.completeWithResult(taskId, degraded, totalTokens, elapsedMs, JsonUtil.toJson(result)) != 1) {
            throw new IllegalStateException("创作任务不再处于运行中");
        }
    }

    @Override
    public PipelineFinalResult findChapterResult(Long taskId) {
        String payload = baseMapper.selectChapterResult(taskId);
        return payload == null ? null : JsonUtil.fromJson(payload, PipelineFinalResult.class);
    }

    @Override
    public void failTask(Long taskId, String error) {
        update(new LambdaUpdateWrapper<CreationTask>()
                .eq(CreationTask::getId, taskId)
                .eq(CreationTask::getStatus, "RUNNING")
                .set(CreationTask::getStatus, "FAILED")
                .set(CreationTask::getError, truncate(error)));
    }

    @Override
    public void advanceStage(Long taskId, String currentStage) {
        CreationTask task = new CreationTask();
        task.setId(taskId);
        task.setCurrentStage(currentStage);
        task.setStatus("RUNNING");
        updateById(task);
    }

    @Override
    public boolean requestCancel(Long taskId) {
        if (taskId == null) {
            return false;
        }
        boolean marked = update(new LambdaUpdateWrapper<CreationTask>()
                .eq(CreationTask::getId, taskId)
                .in(CreationTask::getStatus, "PENDING", "RUNNING")
                .set(CreationTask::getCancelRequested, true));
        if (!marked) {
            return false;
        }
        // 尚未被消费者认领的 PENDING 任务：直接落终态，避免消费者 CAS 抢占后再启动一次模型调用
        update(new LambdaUpdateWrapper<CreationTask>()
                .eq(CreationTask::getId, taskId)
                .eq(CreationTask::getStatus, "PENDING")
                .set(CreationTask::getStatus, "CANCELLED")
                .set(CreationTask::getError, "用户已取消"));
        return true;
    }

    @Override
    public boolean isCancelRequested(Long taskId) {
        if (taskId == null) {
            return false;
        }
        try {
            // 阶段边界高频探测：只取 cancel_requested 列，不拉整行（params JSONB 大字段）
            CreationTask probe = getOne(new LambdaQueryWrapper<CreationTask>()
                    .select(CreationTask::getCancelRequested)
                    .eq(CreationTask::getId, taskId));
            return probe != null && Boolean.TRUE.equals(probe.getCancelRequested());
        } catch (Exception e) {
            // 探测故障按未取消处理：取消是成本优化能力，绝不因查询抖动阻断创作
            log.warn("取消标记查询失败（按未取消处理）: taskId={}, error={}", taskId, e.getMessage());
            return false;
        }
    }

    @Override
    public void cancelTask(Long taskId, String reason) {
        update(new LambdaUpdateWrapper<CreationTask>()
                .eq(CreationTask::getId, taskId)
                .eq(CreationTask::getStatus, "RUNNING")
                .set(CreationTask::getStatus, "CANCELLED")
                .set(CreationTask::getError, truncate(reason)));
    }

    @Override
    public long sumBookTokens(Long bookId) {
        if (bookId == null) {
            return 0;
        }
        try {
            // 聚合在库侧完成；FAILED 任务的消耗同样计入（烧掉的钱不因任务失败而消失）。
            // 预览任务 params.preview=true：成本照记，但不占书级配额（反复预览不该烧穿硬上限）
            return baseMapper.sumBookTokens(bookId);
        } catch (Exception e) {
            log.warn("书级 token 汇总失败（预算查询按 0 处理）: bookId={}, error={}", bookId, e.getMessage());
            return 0;
        }
    }

    /** 截断 */
    private static String truncate(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > 2000 ? error.substring(0, 2000) : error;
    }
}
