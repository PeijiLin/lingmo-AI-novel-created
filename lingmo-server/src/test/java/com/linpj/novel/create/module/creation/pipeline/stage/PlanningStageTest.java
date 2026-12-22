package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.PlannerAgent;
import com.linpj.novel.create.module.creation.agent.PlannerL2Gateway;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.common.config.properties.AutonomyProperties;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateSession;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 规划阶段簇（Task 8 自 CreationPipelineService 拆出）：
 * 候选规划——检查点恢复优先、Planner 失败/空大纲降级章节卡直写、账本异常透传；
 * 主链路规划——断点续跑三重判定（预览除外）、预览不写大纲账本、空大纲与异常均降级直写。
 */
class PlanningStageTest {

    private static final String PLANNING_NODE = "PLANNING";

    private final PlannerAgent plannerAgent = mock(PlannerAgent.class);
    private final CreationTaskService creationTaskService = mock(CreationTaskService.class);
    private final NodeCheckpointService checkpointService = mock(NodeCheckpointService.class);
    private final ChapterOutlineStoreService outlineStoreService = mock(ChapterOutlineStoreService.class);
    private final ContextAssemblyService contextAssemblyService = mock(ContextAssemblyService.class);
    private final StageArtifactStore artifactStore = mock(StageArtifactStore.class);
    private final BookCreationSnapshot snapshot = mock(BookCreationSnapshot.class);
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);

    private PlanningStage stage() {
        return new PlanningStage(plannerAgent, null, null, creationTaskService, checkpointService,
                outlineStoreService, contextAssemblyService, artifactStore,
                new CandidateCheckpointStore(checkpointService), PLANNING_NODE, (req, tid, outline, features) -> { });
    }

    private PipelineRequest snapshotRequest() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(7L);
        request.setChapterId(11L);
        request.setUserInput("续写本章");
        request.setCreationType("续写");
        return request;
    }

    private ChapterOutline outlineWithScene(String location) {
        Scene scene = new Scene();
        scene.setLocation(location);
        ChapterOutline outline = new ChapterOutline();
        outline.setScenes(List.of(scene));
        return outline;
    }

    private CandidateSession candidateWith(StubJournal journal) {
        when(snapshot.request()).thenReturn(snapshotRequest());
        when(snapshot.plannerContext()).thenReturn(mock(PlannerContext.class));
        return new CandidateSession(snapshot, journal);
    }

    @Test
    void candidateRestoredOutlineReplacesCardScenesWithoutPlannerCall() {
        StubJournal journal = new StubJournal();
        ChapterOutline restored = outlineWithScene("恢复场景");
        journal.recoverResult = new CreationPipelineService.CandidateCheckpoint(JsonUtil.toJson(restored), "h");
        ChapterOutline card = new ChapterOutline();

        ChapterOutline result = stage().planCandidateOutline(snapshot, card, candidateWith(journal),
                new StageUsage(), null, 42L);

        assertSame(card, result);
        assertEquals(1, card.getScenes().size());
        assertEquals("恢复场景", card.getScenes().get(0).getLocation());
        verify(plannerAgent, never()).plan(any());
    }

    @Test
    void candidatePlannerSuccessWritesJournalAndUsage() {
        StubJournal journal = new StubJournal();
        ChapterOutline planned = outlineWithScene("新场景");
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(planned, 77L));
        ChapterOutline card = new ChapterOutline();
        StageUsage usage = new StageUsage();

        ChapterOutline result = stage().planCandidateOutline(snapshot, card, candidateWith(journal), usage, null, 42L);

        assertEquals("新场景", result.getScenes().get(0).getLocation());
        assertEquals(77, usage.getTotalTokens());
        assertEquals(1, usage.getStages());
        assertTrue(journal.writes.stream().anyMatch(w -> w.stage() == StageCode.PLANNING));
    }

    @Test
    void candidatePlannerFailureFallsBackToCardOutlineButLedgerFailurePropagates() {
        ChapterOutline card = new ChapterOutline();
        when(plannerAgent.plan(any())).thenThrow(new RuntimeException("planner down"));

        ChapterOutline result = stage().planCandidateOutline(snapshot, card,
                candidateWith(new StubJournal()), new StageUsage(), null, 42L);
        assertSame(card, result);

        BookLeaseLost leaseLost = new BookLeaseLost();
        org.mockito.Mockito.doThrow(leaseLost).when(plannerAgent).plan(any());
        assertSame(leaseLost, assertThrows(BookLeaseLost.class,
                () -> stage().planCandidateOutline(snapshot, card, candidateWith(new StubJournal()),
                        new StageUsage(), null, 42L)));
    }

    @Test
    void candidateEmptyScenesFallsBackToCardOutline() {
        ChapterOutline planned = new ChapterOutline();
        planned.setScenes(List.of());
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(planned, 3L));
        ChapterOutline card = new ChapterOutline();
        card.setScenes(List.of(new Scene()));

        ChapterOutline result = stage().planCandidateOutline(snapshot, card,
                candidateWith(new StubJournal()), new StageUsage(), null, 42L);

        assertSame(card, result);
        assertEquals(1, card.getScenes().size());
    }

    @Test
    void mainPlanningResumesFromCheckpointWithoutPlannerCall() {
        ChapterOutline resumed = outlineWithScene("续跑大纲");
        when(checkpointService.isResumable(eq(42L), eq(PLANNING_NODE), any())).thenReturn(true);
        when(outlineStoreService.loadLatest(7L, 11L)).thenReturn(resumed);
        PipelineRequest request = snapshotRequest();

        PlanOutcome outcome = stage().runPlanning(request, 42L, emitter, new StageUsage(), 4, Map.of());

        assertSame(resumed, outcome.outline());
        assertFalse(outcome.degraded());
        verify(plannerAgent, never()).plan(any());
        verify(creationTaskService).advanceStage(42L, StageCode.PLANNING.name());
    }

    @Test
    void mainPlanningPreviewSkipsResumeAndOutlineLedger() {
        PipelineRequest request = snapshotRequest();
        request.setPreview(true);
        ChapterOutline planned = outlineWithScene("预览大纲");
        when(contextAssemblyService.assemblePlannerContext(any())).thenReturn(mock(PlannerContext.class));
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(planned, 55L));
        StageUsage usage = new StageUsage();

        PlanOutcome outcome = stage().runPlanning(request, 42L, emitter, usage, 4, Map.of());

        assertSame(planned, outcome.outline());
        assertFalse(outcome.degraded());
        verify(checkpointService, never()).isResumable(any(), any(), any());
        verify(outlineStoreService, never()).saveOutline(any(), any(), any());
        verify(artifactStore).saveArtifact(42L, StageCode.PLANNING, 1, planned, 55L);
        verify(checkpointService).markSucceeded(eq(42L), eq(PLANNING_NODE), any(), eq(55), org.mockito.ArgumentMatchers.isNull());
    }

    @Test
    void mainPlanningEmptyOutlineAndPlannerFailureBothDegrade() {
        PipelineRequest request = snapshotRequest();
        when(contextAssemblyService.assemblePlannerContext(any())).thenReturn(mock(PlannerContext.class));
        when(plannerAgent.plan(any())).thenReturn(new PlannerAgent.PlanResult(null, 5L));

        PlanOutcome empty = stage().runPlanning(request, 42L, emitter, new StageUsage(), 4, Map.of());
        assertTrue(empty.degraded());
        assertEquals(null, empty.outline());

        org.mockito.Mockito.doThrow(new RuntimeException("planner down")).when(plannerAgent).plan(any());
        PlanOutcome failed = stage().runPlanning(request, 42L, emitter, new StageUsage(), 4, Map.of());
        assertTrue(failed.degraded());
        assertEquals(null, failed.outline());
    }

    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        CreationPipelineService.CandidateCheckpoint recoverResult;
        final List<Write> writes = new java.util.ArrayList<>();

        record Write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String hash) { }

        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) {
            writes.add(new Write(stage, round, artifact, tokens, checkedText, resumeInputHash));
        }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
            return recoverResult;
        }
        @Override public long recordedTokens() { return 0; }
    }
}
