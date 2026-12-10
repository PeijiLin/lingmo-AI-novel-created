package com.linpj.novel.create.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.mapper.novel.CreationStageArtifactMapper;
import com.linpj.novel.create.pojo.entity.CreationStageArtifact;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.utils.DraftTextSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 阶段产物落库簇（Task 8 自 CreationPipelineService 拆出）：阶段产物实时落库
 * （异常中断后产物仍在，支持基于 last artifact 续跑）、落库前内部标记剥离、
 * 最近产物文本读回。埋点故障静默——落库能力是旁路，绝不反向中断管道。
 * 逻辑与拆分前逐字一致，仅依赖收敛为 CreationStageArtifactMapper 一项。
 */
public final class StageArtifactStore {

    private static final Logger log = LoggerFactory.getLogger(StageArtifactStore.class);

    private final CreationStageArtifactMapper artifactMapper;

    public StageArtifactStore(CreationStageArtifactMapper artifactMapper) {
        this.artifactMapper = artifactMapper;
    }

    /** 阶段产物实时落库（异常中断后产物仍在，支持基于 last artifact 续跑——阶段三接口预留） */
    public void saveArtifact(Long taskId, StageCode stage, int round, Object artifact, long tokens) {
        if (artifact == null) {
            // artifact 列为 JSONB NOT NULL：空产物直接跳过，避免约束违反导致的无效落库
            log.debug("阶段产物为空，跳过落库: taskId={}, stage={}, round={}", taskId, stage, round);
            return;
        }
        try {
            CreationStageArtifact record = new CreationStageArtifact();
            record.setTaskId(taskId);
            record.setStage(stage.name());
            record.setRound(round);
            record.setArtifact(cleanArtifact(artifact));
            record.setTokens((int) Math.min(Integer.MAX_VALUE, tokens));
            record.setElapsedMs(0L);
            artifactMapper.insert(record);
        } catch (Exception e) {
            // 埋点落库失败不中断管道，仅记录日志
            log.error("阶段产物落库失败: taskId={}, stage={}", taskId, stage, e);
        }
    }

    /** 阶段产物落库前剥离内部标记（异步任务终稿取回也走这里）。 */
    public static Object cleanArtifact(Object artifact) {
        if (artifact instanceof String text) {
            return DraftTextSanitizer.clean(text);
        }
        if (artifact instanceof Map<?, ?> map && map.get("text") instanceof String text) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, value) -> copy.put(String.valueOf(key), value));
            copy.put("text", DraftTextSanitizer.clean(text));
            return copy;
        }
        return artifact;
    }

    /**
     * 读回最近一次阶段产物的文本字段（F2 第二批：Writer 成稿断点恢复）。
     * 兼容两种 artifact 形态：{"text": "..."}（写作产物）与纯字符串。
     *
     * @return 无产物/结构不符/通道故障时返回 null（调用方回退正常执行——宁可重做）
     */
    public String loadArtifactText(Long taskId, StageCode stage, int round) {
        try {
            CreationStageArtifact record = artifactMapper.selectOne(
                    new LambdaQueryWrapper<CreationStageArtifact>()
                            .eq(CreationStageArtifact::getTaskId, taskId)
                            .eq(CreationStageArtifact::getStage, stage.name())
                            .eq(CreationStageArtifact::getRound, round)
                            .orderByDesc(CreationStageArtifact::getId)
                            .last("LIMIT 1"));
            if (record == null || record.getArtifact() == null) {
                return null;
            }
            Object artifact = record.getArtifact();
            if (artifact instanceof Map<?, ?> map && map.get("text") != null) {
                return String.valueOf(map.get("text"));
            }
            if (artifact instanceof String text && !text.isBlank()) {
                return text;
            }
            return null;
        } catch (Exception e) {
            log.warn("阶段产物读回失败（按无产物处理，回退重写）: taskId={}, stage={}, error={}",
                    taskId, stage, e.getMessage());
            return null;
        }
    }
}
