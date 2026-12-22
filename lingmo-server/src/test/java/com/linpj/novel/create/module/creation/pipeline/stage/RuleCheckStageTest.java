package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckContext;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckResult;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;
import com.linpj.novel.create.module.worldstate.rule.RuleSeverity;
import com.linpj.novel.create.module.worldstate.rule.RuleStage;
import com.linpj.novel.create.module.worldstate.rule.RuleViolation;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 确定性规则校验簇（Task 8 自 CreationPipelineService 拆出）：
 * ruleRouting 总闸关时逐字节原样；无规则执行不产生空产物；阻塞违规并入报告
 * （HIGH 强制不通过）；影子命中只落档不阻塞；豁免/保护区装配故障容忍；
 * 校验整体故障返回 null 跳过（不阻断管道）。
 */
class RuleCheckStageTest {

    private static final int RULE_CHECK_ROUND = 97;

    private final RuleChecker ruleChecker = mock(RuleChecker.class);
    private final RuleExemptionService exemptionService = mock(RuleExemptionService.class);
    private final StageArtifactStore artifactStore = mock(StageArtifactStore.class);

    private RuleCheckStage stage() {
        return new RuleCheckStage(ruleChecker, exemptionService, artifactStore, RULE_CHECK_ROUND);
    }

    private PipelineRequest request() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setTargetWordCount(3000);
        request.setPov("第三人称");
        return request;
    }

    private CriticAgent.ReviewResult baseReview() {
        ReviewReport report = new ReviewReport();
        report.setApproved(true);
        report.setOverallScore(9);
        report.setIssues(List.of());
        return new CriticAgent.ReviewResult(report, 42L);
    }

    private RuleCheckResult result(Set<String> executed, List<RuleViolation> blocking, List<RuleViolation> shadow) {
        RuleCheckResult result = mock(RuleCheckResult.class);
        when(result.getExecutedRules()).thenReturn(executed);
        when(result.getBlocking()).thenReturn(blocking);
        when(result.getShadow()).thenReturn(shadow);
        when(result.getFailedRules()).thenReturn(Set.of());
        return result;
    }

    private RuleViolation violation(RuleSeverity severity) {
        RuleViolation violation = new RuleViolation();
        violation.setRuleId("RC-1");
        violation.setSeverity(severity);
        violation.setEvidence("证据");
        violation.setSuggestion("修订");
        return violation;
    }

    @Test
    void routingOffReturnsBaseUntouched() {
        var base = baseReview();

        var returned = stage().reviewWithRules(request(), 42L, "正文", new ChapterOutline(), base, Map.of());

        assertSame(base, returned);
        verify(ruleChecker, never()).check(any());
    }

    @Test
    void noExecutedRulesReturnsBaseWithoutArtifact() {
        RuleCheckResult empty = result(Set.of(), List.of(), List.of());
        when(ruleChecker.check(any())).thenReturn(empty);
        var base = baseReview();

        var returned = stage().reviewWithRules(request(), 42L, "正文", new ChapterOutline(), base,
                Map.of("ruleRouting", true));

        assertSame(base, returned);
        verify(artifactStore, never()).saveArtifact(any(), any(), any(Integer.class), any(), any(Long.class));
    }

    @Test
    void blockingHighViolationMergesAndRejectsWithArtifact() {
        RuleCheckResult rules = result(Set.of("RC-1"), List.of(violation(RuleSeverity.HIGH)), List.of());
        when(ruleChecker.check(any())).thenReturn(rules);
        var base = baseReview();

        var returned = stage().reviewWithRules(request(), 42L, "正文", new ChapterOutline(), base,
                Map.of("ruleRouting", true));

        assertFalse(returned.report().isApproved());
        assertEquals(42L, returned.tokens());
        assertEquals(1, returned.report().getIssues().size());
        verify(artifactStore).saveArtifact(eq(42L), eq(StageCode.CRITIC), eq(RULE_CHECK_ROUND), any(), eq(0L));
    }

    @Test
    void contextAssemblyForwardsRequestAndExemptions() {
        RuleCheckResult rules = result(Set.of("RC-1"), List.of(), List.of());
        when(ruleChecker.check(any())).thenReturn(rules);
        when(exemptionService.listExemptedRules(7L)).thenReturn(Set.of("RC-EXEMPT"));
        when(exemptionService.listProtectedRules(7L, 11L)).thenReturn(Set.of("RC-PROT"));
        ChapterOutline outline = new ChapterOutline();

        stage().runRuleCheck(request(), 42L, RuleStage.DRAFT, "正文稿", outline);

        ArgumentCaptor<RuleCheckContext> captor = ArgumentCaptor.forClass(RuleCheckContext.class);
        verify(ruleChecker).check(captor.capture());
        RuleCheckContext context = captor.getValue();
        assertEquals(7L, context.getBookId());
        assertEquals(11L, context.getChapterId());
        assertEquals("正文稿", context.getDraft());
        assertSame(outline, context.getOutline());
        assertEquals(3000, context.getTargetWordCount());
        assertEquals("第三人称", context.getPov());
        assertEquals(Set.of("RC-EXEMPT"), context.getExemptedRules());
        assertEquals(Set.of("RC-PROT"), context.getProtectedRules());
    }

    @Test
    void exemptionFailureToleratedAndShadowOnlySavesArtifact() {
        RuleCheckResult rules = result(Set.of("RC-1"), List.of(), List.of(violation(RuleSeverity.LOW)));
        when(ruleChecker.check(any())).thenReturn(rules);
        when(exemptionService.listExemptedRules(any())).thenThrow(new RuntimeException("exempt down"));
        when(exemptionService.listProtectedRules(any(), any())).thenThrow(new RuntimeException("prot down"));

        RuleCheckResult returned = stage().runRuleCheck(request(), 42L, RuleStage.DRAFT, "正文", new ChapterOutline());

        assertSame(rules, returned);
        verify(artifactStore).saveArtifact(any(), eq(StageCode.CRITIC), eq(RULE_CHECK_ROUND), any(), eq(0L));
    }

    @Test
    void checkerFailureReturnsNullAndBaseUntouched() {
        when(ruleChecker.check(any())).thenThrow(new RuntimeException("checker down"));
        var base = baseReview();

        assertNull(stage().runRuleCheck(request(), 42L, RuleStage.DRAFT, "正文", new ChapterOutline()));
        assertSame(base, stage().reviewWithRules(request(), 42L, "正文", new ChapterOutline(), base,
                Map.of("ruleRouting", true)));
    }

    @Test
    void outlinePreCheckRespectsRoutingSwitch() {
        stage().runOutlineRuleCheck(request(), 42L, new ChapterOutline(), Map.of());
        verify(ruleChecker, never()).check(any());

        RuleCheckResult executed = result(Set.of("RC-1"), List.of(), List.of());
        when(ruleChecker.check(any())).thenReturn(executed);
        stage().runOutlineRuleCheck(request(), 42L, new ChapterOutline(), Map.of("ruleRouting", true));

        ArgumentCaptor<RuleCheckContext> captor = ArgumentCaptor.forClass(RuleCheckContext.class);
        verify(ruleChecker).check(captor.capture());
        assertEquals(RuleStage.OUTLINE, captor.getValue().getStage());
        assertTrue(captor.getValue().getDraft() == null);
    }
}
