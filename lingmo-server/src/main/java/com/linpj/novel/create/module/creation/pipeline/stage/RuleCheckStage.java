package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.worldstate.rule.NarrativeZone;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckContext;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckResult;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;
import com.linpj.novel.create.module.worldstate.rule.RuleStage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 确定性规则校验簇（Task 8 自 CreationPipelineService 拆出，N3/N5 节点）：
 * ruleRouting 总闸门控、豁免/保护区装配容错、空执行不落产物、影子命中只落档、
 * 阻塞违规并入 Critic 报告。规则校验故障不阻断管道（返回 null 跳过）。
 * 逻辑与拆分前逐字一致；{@code ruleExemptionService} 可空。
 */
public final class RuleCheckStage {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(RuleCheckStage.class);

    /** 规则检查器 */
    private final RuleChecker ruleChecker;
    /** 规则豁免服务 */
    private final RuleExemptionService ruleExemptionService;
    /** 产物存储 */
    private final StageArtifactStore artifactStore;
    /** 规则检查轮次 */
    private final int ruleCheckRound;

    public RuleCheckStage(RuleChecker ruleChecker, RuleExemptionService ruleExemptionService,
                          StageArtifactStore artifactStore, int ruleCheckRound) {
        this.ruleChecker = ruleChecker;
        this.ruleExemptionService = ruleExemptionService;
        this.artifactStore = artifactStore;
        this.ruleCheckRound = ruleCheckRound;
    }

    /**
     * N5 前置：在 Critic 评审结果上并入规则校验。
     *
     * - ruleRouting 关闭（默认）：原样返回，管道行为与主线完全一致（TC-32 关开关回归）
     * - 阻塞级违规以 Critic Issue 同构形式并入（severity/type/evidence/suggestion），
     *   复用既有 shouldRewrite 分流：HIGH 强制重写、MEDIUM 附建议一轮——不发明新控制流
     * - P6 不可让渡：Critic 故障降级（视为通过）时，阻塞级规则违规仍然强制重写
     *
     * @return 并入规则后的评审结果（token 计 Critic 原值，规则校验为代码组件无 token）
     */
    public CriticAgent.ReviewResult reviewWithRules(PipelineRequest request, Long taskId, String draft,
                                                    ChapterOutline outline, CriticAgent.ReviewResult base,
                                                    Map<String, Boolean> features) {
        if (!Boolean.TRUE.equals(features.get("ruleRouting"))) {
            return base;
        }
        RuleCheckResult rules = runRuleCheck(request, taskId, RuleStage.DRAFT, draft, outline);
        if (rules == null) {
            return base;
        }
        return new CriticAgent.ReviewResult(
                ReviewDecisions.mergeRulesIntoReport(base.report(), rules.getBlocking()), base.tokens());
    }

    /** N3 细纲预审：仅记录与落档（阻塞决策待人审卡点 B4/M3；当前规则集均为 DRAFT 时机，OUTLINE 上下文为接线预留） */
    public void runOutlineRuleCheck(PipelineRequest request, Long taskId, ChapterOutline outline,
                                    Map<String, Boolean> features) {
        if (!Boolean.TRUE.equals(features.get("ruleRouting"))) {
            return;
        }
        runRuleCheck(request, taskId, RuleStage.OUTLINE, null, outline);
    }

    /**
     * 执行规则校验并落档（RULE_CHECK_ROUND=97 区别于 Critic 评审轮次）。
     *
     * @return 校验结果；无已启用规则执行（全 OFF / 时机无匹配）时返回 null——不产生空产物
     */
    public RuleCheckResult runRuleCheck(PipelineRequest request, Long taskId, RuleStage stage,
                                        String draft, ChapterOutline outline) {
        try {
            RuleCheckContext context = RuleCheckContext.of(stage);
            context.setBookId(request.getBookId());
            context.setChapterId(request.getChapterId());
            context.setDraft(draft);
            context.setOutline(outline);
            context.setTargetWordCount(request.getTargetWordCount());
            context.setPov(request.getPov());
            // 叙诡保护区（E5）：只认大纲里作者显式声明（评审 N2），模型自由发挥不算
            context.setUnreliableZone(NarrativeZone.declaresUnreliable(outline));
            // 误报豁免装配（M3-D6）：作者标记过的规则对本书静默；服务缺失/故障容忍为空集
            if (ruleExemptionService != null) {
                try {
                    context.setExemptedRules(ruleExemptionService.listExemptedRules(request.getBookId()));
                } catch (Exception e) {
                    log.warn("豁免清单加载失败（按无豁免继续）: bookId={}", request.getBookId());
                }
                try {
                    // 区间保护（E5）：区间内只告警不阻塞，避免为保叙诡章而整本关规则
                    context.setProtectedRules(ruleExemptionService.listProtectedRules(
                            request.getBookId(), request.getChapterId()));
                } catch (Exception e) {
                    log.warn("保护区清单加载失败（按无保护区继续）: bookId={}", request.getBookId());
                }
            }
            RuleCheckResult result = ruleChecker.check(context);
            if (result.getExecutedRules().isEmpty()) {
                return null;
            }
            if (!result.getShadow().isEmpty()) {
                // 影子态违规：只记录（分级上线观测数据，不参与阻塞）
                log.info("规则影子命中（不阻塞）: taskId={}, shadow={}", taskId, result.getShadow());
            }
            if (!result.getBlocking().isEmpty() || !result.getShadow().isEmpty()) {
                artifactStore.saveArtifact(taskId, StageCode.CRITIC, ruleCheckRound,
                        Map.of("stage", stage.name(), "blocking", result.getBlocking(),
                                "shadow", result.getShadow()), 0);
            }
            return result;
        } catch (Exception e) {
            // 规则校验故障不阻断管道（RuleChecker 内已降级单规则，此处兜底整体故障）
            log.warn("规则校验失败（跳过，管道继续）: taskId={}", taskId, e);
            return null;
        }
    }
}
