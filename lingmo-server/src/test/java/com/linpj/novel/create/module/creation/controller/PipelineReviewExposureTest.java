package com.linpj.novel.create.module.creation.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.entity.CreationStageArtifact;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.creation.entity.CreationTask;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewDigest;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 六维评审与 PRECISE 双稿的读取契约测试（前端可视化的后端依赖）。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PipelineReviewExposureTest {

    @Mock private CreationPipelineService pipelineService;
    @Mock private CreationTaskService creationTaskService;
    @Mock private InputGuard inputGuard;
    @Mock private SafetyAuditService safetyAuditService;
    @Mock private NodeCheckpointService checkpointService;
    @Mock private CreationStageArtifactMapper artifactMapper;
    @Mock private BookOwnershipService ownership;

    private CreationPipelineController controller;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                CreationStageArtifact.class);
    }

    @BeforeEach
    void setUp() {
        controller = new CreationPipelineController(pipelineService, creationTaskService,
                inputGuard, safetyAuditService, checkpointService, artifactMapper, ownership);
        when(ownership.requireOwnedBook(any())).thenReturn(new BookInfo());
        CreationTask task = new CreationTask();
        task.setId(9L);
        task.setBookId(1L);
        task.setStatus("SUCCEEDED");
        when(creationTaskService.getById(9L)).thenReturn(task);
        when(checkpointService.succeededNodes(9L)).thenReturn(java.util.Set.of());
    }

    private static ReviewReport report() {
        ReviewReport report = new ReviewReport();
        report.setApproved(true);
        report.setOverallScore(8);
        report.setReadOnScore(5);
        report.setSummary("结局钩子偏弱");
        Map<String, Integer> scores = new LinkedHashMap<>();
        String[] dims = ReviewReport.DIMENSIONS;
        int[] values = {4, 3, 2, 5, 4, 1};
        for (int i = 0; i < dims.length; i += 1) scores.put(dims[i], values[i]);
        report.setDimensionScores(scores);
        return report;
    }

    private static CreationStageArtifact artifact(String stage, int round, Object payload) {
        CreationStageArtifact item = new CreationStageArtifact();
        item.setTaskId(9L);
        item.setStage(stage);
        item.setRound(round);
        item.setArtifact(payload);
        item.setTokens(100);
        return item;
    }

    @Test
    void 评审事件携带六维分数与朱砂阈值标记() {
        StageEvent event = StageEvent.review(report());
        assertEquals("CRITIC", event.getCode());
        assertEquals("REVIEW", event.getStatus());
        ReviewDigest digest = event.getReview();
        assertNotNull(digest);
        assertEquals(6, digest.getScores().size());
        assertEquals(4, digest.getScores().get("PLOT_ADVANCE"));
        assertEquals(List.of("CONFLICT", "ENDING_HOOK"), digest.getLowDimensions());
        assertEquals(8, digest.getOverallScore());
        assertEquals(5, digest.getReadOnScore());
    }

    @Test
    void run产物摘要只为评审产物附带评审摘要() {
        when(artifactMapper.selectList(any())).thenReturn(List.of(
                artifact("WRITING", 1, Map.of("text", "正文", "variant", 1)),
                artifact("CRITIC", 1, report())));

        BaseResponse<Map<String, Object>> response = controller.queryRun(9L);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> artifacts = (List<Map<String, Object>>) response.getData().get("artifacts");
        assertEquals(2, artifacts.size());
        // 非评审产物（正文 Map）不得被 Gson 解析成空报告挂上去
        assertNull(artifacts.get(0).get("review"));
        Object review = artifacts.get(1).get("review");
        assertTrue(review instanceof ReviewDigest);
        assertEquals(6, ((ReviewDigest) review).getScores().size());
    }

    @Test
    void 双稿接口按采纳结果标记甲乙稿() {
        when(artifactMapper.selectList(any())).thenReturn(List.of(
                artifact("WRITING", 1, Map.of("text", "甲稿正文", "variant", 1)),
                artifact("WRITING", 98, Map.of("text", "乙稿正文", "variant", 2, "note", "precise-variant-2")),
                // 定稿 gate 修复稿与重写稿没有 variant，不得混进对比
                artifact("WRITING", 95, Map.of("text", "修复稿正文", "action", "REWRITE")),
                artifact("WRITING", 2, Map.of("text", "重写稿正文")),
                artifact("CRITIC", 1, Map.of("pairwise", List.of("A", "B"), "winner", "B"))
        ));

        BaseResponse<Map<String, Object>> response = controller.queryDrafts(9L);

        assertEquals("B", response.getData().get("winner"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> drafts = (List<Map<String, Object>>) response.getData().get("drafts");
        assertEquals(2, drafts.size());
        assertEquals("甲稿正文", drafts.get(0).get("text"));
        assertEquals(true, drafts.get(0).get("rejected"));
        assertEquals("乙稿正文", drafts.get(1).get("text"));
        assertEquals(false, drafts.get(1).get("rejected"));
    }

    @Test
    void 双稿接口在无pairwise产物时按采纳落账判定() {
        when(artifactMapper.selectList(any())).thenReturn(List.of(
                artifact("WRITING", 1, Map.of("text", "甲稿正文", "variant", 1)),
                artifact("WRITING", 98, Map.of("text", "乙稿正文", "variant", 2)),
                artifact("CRITIC", 96, Map.of("winner", "A", "variant", 1, "adoptedRound", 1))
        ));

        BaseResponse<Map<String, Object>> response = controller.queryDrafts(9L);

        assertEquals("A", response.getData().get("winner"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> drafts = (List<Map<String, Object>>) response.getData().get("drafts");
        assertEquals(false, drafts.get(0).get("rejected"));
        assertEquals(true, drafts.get(1).get("rejected"));
    }
}
