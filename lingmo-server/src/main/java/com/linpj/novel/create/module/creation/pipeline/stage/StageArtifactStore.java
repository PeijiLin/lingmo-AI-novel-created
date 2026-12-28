package com.linpj.novel.create.module.creation.pipeline.stage;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.pojo.CreationStageArtifact;
import com.linpj.novel.create.module.creation.agent.context.PromptManifest;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.common.utils.DraftTextSanitizer;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 阶段产物落库簇（Task 8 自 CreationPipelineService 拆出）：阶段产物实时落库
 * （异常中断后产物仍在，支持基于 last artifact 续跑）、落库前内部标记剥离、
 * 最近产物文本读回。埋点故障静默——落库能力是旁路，绝不反向中断管道。
 * 逻辑与拆分前逐字一致，仅依赖收敛为 CreationStageArtifactMapper 一项。
 */
public final class StageArtifactStore {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(StageArtifactStore.class);

    /** 产物映射器 */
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

    /** 把装配清单转为产物结构（agent/版本/系统指纹/估算输入与各段计量），供落盘与候选 journal 共用 */
    public static Map<String, Object> manifestArtifact(PromptManifest manifest) {
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("agent", manifest.agent());
        artifact.put("promptVersion", manifest.promptVersion());
        artifact.put("systemHash", manifest.systemHash());
        artifact.put("inputTokensEst", manifest.inputTokensEst());
        artifact.put("cacheHitTokensEst", manifest.cacheHitTokensEst());
        List<Map<String, Object>> sections = new ArrayList<>();
        for (PromptManifest.SectionStat stat : manifest.sections()) {
            Map<String, Object> section = new LinkedHashMap<>();
            section.put("id", stat.id());
            section.put("layer", stat.layer());
            section.put("hash", stat.hash());
            section.put("chars", stat.chars());
            section.put("tokens", stat.tokens());
            section.put("trimmed", stat.trimmed());
            section.put("trimKind", stat.trimKind());
            sections.add(section);
        }
        artifact.put("sections", sections);
        return artifact;
    }

    /** 装配清单落 CONTEXT 产物（旁路观测：inputFingerprint=systemHash，失败静默不阻断生成） */
    public void saveManifest(Long taskId, String agent, int round, PromptManifest manifest) {
        if (taskId == null || manifest == null) {
            return;
        }
        try {
            CreationStageArtifact record = new CreationStageArtifact();
            record.setTaskId(taskId);
            record.setStage(StageCode.CONTEXT.name());
            record.setRound(round);
            record.setArtifact(manifestArtifact(manifest));
            record.setTokens(manifest.inputTokensEst());
            record.setElapsedMs(0L);
            record.setInputFingerprint(manifest.systemHash());
            artifactMapper.insert(record);
        } catch (Exception e) {
            log.warn("装配清单落库失败（旁路观测，不影响生成）: taskId={}, agent={}, error={}", taskId, agent, e.getMessage());
        }
    }

    /** 候选链路：把装配清单经 journal 落 CONTEXT 产物（观测旁路，失败只 WARN 不影响生成） */
    public static void saveManifestToJournal(CreationPipelineService.CandidateJournal journal, int round,
                                             PromptManifest manifest) {
        if (journal == null || manifest == null) {
            return;
        }
        try {
            journal.write(StageCode.CONTEXT, round, manifestArtifact(manifest), manifest.inputTokensEst(), null, null);
        } catch (Exception e) {
            log.warn("候选装配清单落盘失败（旁路观测，不影响生成）: round={}, error={}", round, e.getMessage());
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
     * 读回最近一次阶段产物的评审报告（F2：CRITIC 首审/润色复核断点恢复）。
     * 兼容对象与 JSONB 读回的 Map 形态；结构不符/通道故障返回 null（调用方回退正常重审）。
     */
    public ReviewReport loadArtifactReport(Long taskId, StageCode stage, int round) {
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
            Object raw = record.getArtifact();
            ReviewReport report;
            if (raw instanceof ReviewReport direct) {
                report = direct;
            } else {
                report = JsonUtil.fromJson(JsonUtil.toJson(raw), ReviewReport.class);
            }
            if (report == null || report.getDimensionScores() == null || report.getDimensionScores().isEmpty()) {
                return null;
            }
            return report;
        } catch (Exception e) {
            log.warn("评审产物读回失败（按无产物处理，回退重审）: taskId={}, stage={}, round={}, error={}",
                    taskId, stage, round, e.getMessage());
            return null;
        }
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
