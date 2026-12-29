package com.linpj.novel.create.module.creation.pipeline;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.common.config.properties.PipelineFeatures;
import com.linpj.novel.create.common.utils.DraftStreamSanitizer;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.agent.PlannerAgent;
import com.linpj.novel.create.module.creation.agent.PolisherAgent;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateCheckpoint;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateJournal;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.service.ChapterOutlineStoreService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckResult;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.service.ContextAssemblyService;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ProgressEmitter.bridging 单元测试：验证攒批合并、内部标签清洗、阶段前刷出及监听器异常隔离。
 */
class ProgressEmitterBridgingTest {

    private record Emitted(String event, String data) {}

    @Test
    void bridging_batchesContent_sanitizesInternalTags_andFlushesBeforeStage() {
        List<Emitted> events = new ArrayList<>();
        ProgressEmitter emitter = ProgressEmitter.bridging(
                Duration.ofSeconds(5), 64,
                (event, data) -> events.add(new Emitted(event, data)));
        emitter.setContentFilter(new DraftStreamSanitizer());

        emitter.emitContent("<think>secret</think>正文第一句");
        emitter.emitContent("第二句");
        emitter.emitStage(StageEvent.revision(StageCode.WRITING, 2));
        emitter.emitContent("<thi");
        emitter.emitContent("nk>hidden</think>第三句");
        emitter.complete();

        assertEquals(3, events.size());
        assertEquals("content", events.get(0).event());
        assertEquals("stage", events.get(1).event());
        assertEquals("content", events.get(2).event());

        @SuppressWarnings("unchecked")
        Map<String, Object> firstContent = JsonUtil.fromJson(events.get(0).data(), Map.class);
        assertEquals("正文第一句第二句", firstContent.get("text"));
        assertFalse(events.get(0).data().contains("<think>"));
        assertFalse(events.get(0).data().contains("secret"));

        StageEvent stage = JsonUtil.fromJson(events.get(1).data(), StageEvent.class);
        assertEquals("WRITING", stage.getCode());
        assertEquals("REVISION", stage.getStatus());
        assertEquals(2, stage.getRound());

        @SuppressWarnings("unchecked")
        Map<String, Object> secondContent = JsonUtil.fromJson(events.get(2).data(), Map.class);
        assertEquals("第三句", secondContent.get("text"));
        assertFalse(events.get(2).data().contains("hidden"));
        assertFalse(events.get(2).data().contains("think"));
    }

    @Test
    void bridging_swallowsListenerException() {
        AtomicInteger calls = new AtomicInteger();
        List<Emitted> deliveredAfterFailure = new ArrayList<>();
        ProgressEmitter emitter = ProgressEmitter.bridging(Duration.ZERO, 0, (event, data) -> {
            if (calls.incrementAndGet() == 1) {
                throw new RuntimeException("simulated downstream failure");
            }
            deliveredAfterFailure.add(new Emitted(event, data));
        });

        assertDoesNotThrow(() -> {
            emitter.emitContent("第一段");
            emitter.emitContent("第二段");
            emitter.emitStage(StageEvent.completed(false, null));
            emitter.complete();
        });

        assertTrue(calls.get() >= 3);
        assertEquals(2, deliveredAfterFailure.size());
        assertEquals("content", deliveredAfterFailure.get(0).event());
        assertEquals("stage", deliveredAfterFailure.get(1).event());
    }

    @Test
    void bridging_completeFlushesRemainingSanitizerTailAndContentBuffer() {
        List<Emitted> events = new ArrayList<>();
        ProgressEmitter emitter = ProgressEmitter.bridging(
                Duration.ofSeconds(5), 64,
                (event, data) -> events.add(new Emitted(event, data)));
        emitter.setContentFilter(new DraftStreamSanitizer());

        emitter.emitContent("末尾安全文本<think>未闭合思考");
        emitter.complete();

        assertEquals(1, events.size());
        assertEquals("content", events.get(0).event());
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = JsonUtil.fromJson(events.get(0).data(), Map.class);
        assertEquals("末尾安全文本", payload.get("text"));
    }

    @Test
    void runCandidate_usesJournalProgressEmitter_andFlushesOnComplete() {
        WriterAgent writerAgent = mock(WriterAgent.class);
        CriticAgent criticAgent = mock(CriticAgent.class);
        RuleChecker ruleChecker = mock(RuleChecker.class);
        SafetyAuditService safetyAudit = mock(SafetyAuditService.class);
        SensitiveTerms sensitiveTerms = new SensitiveTerms();
        FinalDraftGate finalDraftGate = new FinalDraftGate(sensitiveTerms, safetyAudit);
        StreamSafetyGate streamSafetyGate = new StreamSafetyGate(sensitiveTerms, safetyAudit);

        CreationPipelineService service = new CreationPipelineService(
                writerAgent, criticAgent, mock(PlannerAgent.class), mock(PolisherAgent.class),
                mock(CreationTaskService.class), mock(CreationStageArtifactMapper.class),
                mock(ContextAssemblyService.class), mock(PlotThreadService.class),
                mock(ChapterOutlineStoreService.class), mock(CreationEventProducer.class),
                new PipelineFeatures(), ruleChecker, mock(RuleExemptionService.class),
                finalDraftGate, streamSafetyGate, new PipelineBudgetProperties(),
                null, null, null, null, null, null, null);

        when(writerAgent.write(any(), any())).thenAnswer(invocation -> {
            Consumer<String> sink = invocation.getArgument(1);
            sink.accept("<THINK>内部推理</THINK>雨夜");
            sink.accept("渡船未归。");
            return new WriterAgent.WriteResult("雨夜渡船未归。", 40L);
        });
        ReviewReport approved = new ReviewReport();
        approved.setApproved(true);
        approved.setOverallScore(9);
        approved.setIssues(List.of());
        when(criticAgent.review(any())).thenReturn(new CriticAgent.ReviewResult(approved, 15L));
        when(ruleChecker.check(any())).thenReturn(new RuleCheckResult());

        List<Emitted> events = new ArrayList<>();
        ProgressEmitter bridged = ProgressEmitter.bridging(
                Duration.ofSeconds(5), 64,
                (event, data) -> events.add(new Emitted(event, data)));
        bridged.setContentFilter(new DraftStreamSanitizer());

        CandidateJournal journal = new CandidateJournal() {
            @Override
            public void renew() {
            }

            @Override
            public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText,
                              String resumeInputHash) {
            }

            @Override
            public CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
                return null;
            }

            @Override
            public long recordedTokens() {
                return 0L;
            }

            @Override
            public ProgressEmitter progressEmitter() {
                return bridged;
            }
        };

        UUID key = UUID.randomUUID();
        var card = new ChapterCard(key, "渡口", "找到渡船", "旧友现身", 1600, "次日");
        var facts = new FrozenRuleFacts(List.of(), List.of(), Map.of(), Map.of(), Map.of(), List.of(),
                List.of(), List.of(), List.of(), Map.of(), Set.of(), Set.of(), Map.of());
        var snapshot = new BookCreationSnapshot(1, 2L, 1L, 3L, 4L, key, 2, 1, card, 9L, 1L,
                "第三人称", "简洁", List.of(), "", List.of(), List.of(), List.of(), facts, List.of(), false);

        var outcome = service.runCandidate(99L, snapshot, journal);

        assertEquals("雨夜渡船未归。", outcome.result().text());
        assertEquals(1, events.size());
        assertEquals("content", events.get(0).event());
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = JsonUtil.fromJson(events.get(0).data(), Map.class);
        assertEquals("雨夜渡船未归。", payload.get("text"));
    }

    @Test
    void bridging_revisionResetsSanitizerPendingBuffer_soNextDraftIsNotSwallowed() {
        List<Emitted> events = new ArrayList<>();
        ProgressEmitter emitter = ProgressEmitter.bridging(
                Duration.ofSeconds(5), 64,
                (event, data) -> events.add(new Emitted(event, data)));
        emitter.setContentFilter(new DraftStreamSanitizer());

        emitter.emitContent("第一版<think>未闭合思考");
        emitter.emitStage(StageEvent.revision(StageCode.WRITING, 2));
        emitter.emitContent("第二版正文");
        emitter.complete();

        assertEquals(3, events.size());
        assertEquals("content", events.get(0).event());
        assertEquals("stage", events.get(1).event());
        assertEquals("content", events.get(2).event());

        @SuppressWarnings("unchecked")
        Map<String, Object> first = JsonUtil.fromJson(events.get(0).data(), Map.class);
        assertEquals("第一版", first.get("text"));

        StageEvent stage = JsonUtil.fromJson(events.get(1).data(), StageEvent.class);
        assertEquals("REVISION", stage.getStatus());

        @SuppressWarnings("unchecked")
        Map<String, Object> second = JsonUtil.fromJson(events.get(2).data(), Map.class);
        assertEquals("第二版正文", second.get("text"));
        assertFalse(events.get(2).data().contains("<think>"));
        assertFalse(events.get(2).data().contains("未闭合思考"));
    }
}
