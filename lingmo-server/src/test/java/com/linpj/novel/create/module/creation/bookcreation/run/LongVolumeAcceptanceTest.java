package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonParser;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService.ChapterInput;
import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.creation.pipeline.model.ActionReceipt;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewVo;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookAdoptionServiceTest;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorContextService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorProgressService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.ChapterSettlementCoreTest;
import com.linpj.novel.create.module.creation.bookcreation.chapter.ChapterSettlementServiceTest;

/**
 * L8 长篇验收自动化矩阵（模型与数据库替身；真实模型两卷端到端待上游额度恢复后复跑，见计划 A7/L8 记录）。
 *
 * <p>本类串起跨卷链路中尚未被单环节用例覆盖的三段：
 * <ul>
 *   <li>卷二任务在正式结算水位追平卷一已采用前缀前等待、追平后清除等待并派发首章；</li>
 *   <li>卷二首章冻结快照经 Writer 上下文继承卷一候选的连续性摘要与伏笔事实；</li>
 *   <li>卷末审查确定性预检的跨卷伏笔生命周期（卷一开线告警、跨卷收束后不再告警）。</li>
 * </ul>
 * 其余可复现用例既有覆盖：结算分阶段与重试 {@link ChapterSettlementCoreTest}/
 * {@link ChapterSettlementServiceTest}；采用→结算联动 {@link BookAdoptionServiceTest}；
 * 改稿影响预览与选择性失效 {@link BookRunRevisionServiceTest}；迁移全链幂等
 * WholeBookMigrationIT（mvn -Pwhole-book-integration verify）；卷末报告前端定位
 * WholeBookRunPanel.spec（data-review-jump）。
 */
class LongVolumeAcceptanceTest {

    private static final long RUN_ID = 31L;
    private static final UUID KEY3 = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID KEY4 = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookCreationActionExecutor executor = mock(BookCreationActionExecutor.class);
    private final BookCreationPolicyResolver policies = new BookCreationPolicyResolver(false);
    private final BookRunWakeup wakeup = mock(BookRunWakeup.class);
    private final BookCreationContextService inputs = mock(BookCreationContextService.class);
    private final BookContinuityService continuity = mock(BookContinuityService.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final BookDirectorContextService directorContexts = mock(BookDirectorContextService.class);
    private final BookDirectorProgressService directorProgress = mock(BookDirectorProgressService.class);
    private final BookSettlementMapper settlements = mock(BookSettlementMapper.class);
    private final BookVolumeReviewService reviews = mock(BookVolumeReviewService.class);
    private final BookRunAdvancer advancer = new BookRunAdvancer(runs, new WorkflowStrategy(),
            new BookCreationActionValidator(policies, runs,
                    mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.class)), executor, policies, wakeup, inputs, continuity,
            executions, directorContexts, new BookDirectorProperties(), directorProgress, settlements, reviews);

    private static Run volumeTwoRun(String status, String wait, long version) {
        String baseline = JsonUtil.toJson(new BookContinuationBaseline(3,
                List.of(new DraftRef(51L, 1, 1L), new DraftRef(52L, 2, 1L)), List.of()));
        return new Run(RUN_ID, 8L, 12L, 3L, null, "WORKFLOW", "STANDARD", 3, 4, baseline, "{}", status,
                version, true, true, wait, null, "create-fingerprint");
    }

    @Test
    void volumeTwoWaitsForSettlementOfVolumeOneThenDispatchesItsFirstChapter() {
        // 卷一已采用 2 章但正式结算仅追平到第 1 章 → 卷二首任务必须等待（不读未定型正式状态）
        when(runs.lock(RUN_ID)).thenReturn(
                volumeTwoRun("QUEUED", null, 4L),
                volumeTwoRun("QUEUED", "SETTLEMENT", 5L),
                volumeTwoRun("QUEUED", null, 6L));
        when(settlements.state(8L)).thenReturn(
                new BookSettlementMapper.BookState(8L, 1L, 1, null),
                new BookSettlementMapper.BookState(8L, 1L, 2, null),
                new BookSettlementMapper.BookState(8L, 1L, 2, null));
        when(settlements.maxSettlementOrdinal(8L, 2)).thenReturn(2);
        when(runs.transition(RUN_ID, 4L, "QUEUED", "SETTLEMENT", "等待前文章节正式结算")).thenReturn(1);
        when(runs.transition(RUN_ID, 5L, "QUEUED", null, null)).thenReturn(1);
        when(runs.chapters(RUN_ID)).thenReturn(List.of(
                new Chapter(KEY3.toString(), 3, "PENDING", 0, null, null, null, null, null, null, false, 2500),
                new Chapter(KEY4.toString(), 4, "PENDING", 0, null, null, null, null, null, null, false, 2500)));
        when(executor.execute(any())).thenReturn(
                new ActionReceipt(UUID.randomUUID(), RUN_ID, 99L, ActionReceipt.Status.DISPATCHED));
        when(runs.markRunning(RUN_ID, KEY3.toString(), 99L)).thenReturn(1);
        when(runs.transition(RUN_ID, 6L, "RUNNING", "WAITING_CHILD", null)).thenReturn(1);

        advancer.advance(new BookRunWakeup.Event(RUN_ID, 4L));
        verify(executor, never()).execute(any());

        advancer.advance(new BookRunWakeup.Event(RUN_ID, 5L));
        verify(wakeup).afterTransition(RUN_ID, 6L);
        verify(executor, never()).execute(any());

        advancer.advance(new BookRunWakeup.Event(RUN_ID, 6L));
        verify(executor).execute(argThat((ValidatedCreationAction action) ->
                action.action() == BookCreationAction.GENERATE_NEXT && KEY3.equals(action.targetChapterKey())));
        verify(runs).markRunning(RUN_ID, KEY3.toString(), 99L);
        verify(runs).transition(RUN_ID, 6L, "RUNNING", "WAITING_CHILD", null);
    }

    @Test
    void volumeTwoSnapshotInheritsVolumeOneForeshadowFact() {
        String state = """
                {"schemaVersion":1,"storyTime":"第一天","summary":"林晚收到神秘来信，预言次日在渡口应验。",
                 "facts":[{"kind":"FORESHADOW_OPEN","subject":"神秘来信","detail":"来信没有署名",
                           "evidence":{"paragraph":2,"start":0,"end":3,"quote":"信"}}]}
                """;
        var card = new ChapterCard(KEY3, "第二卷首章", "追查寄信人", "线索指向渡口", 2500, "第二天");
        var snapshot = new BookCreationSnapshot(1, RUN_ID, 8L, 12L, 3L, KEY3, 3, 1, card, null, null,
                "第三人称", "克制", List.of("寄信人身份在第 12 章才揭晓"), "小镇",
                List.of(new BookCreationSnapshot.PriorDraft(52L, 2, 1L, "第二章", "他走到渡口")),
                List.of(),
                List.of(new BookCreationSnapshot.PriorCandidate(19L, KEY4, 2, 3, 17L, "信件尾段",
                        JsonParser.parseString(state), "第一天")),
                new com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts(List.of(), List.of(), Map.of(), Map.of(),
                        Map.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), Set.of(), Set.of(),
                        Map.of()), List.of(), false);

        var writer = snapshot.writer(snapshot.outline());

        assertTrue(writer.getStoryDigest().contains("神秘来信"), writer.getStoryDigest());
        assertTrue(writer.getStoryDigest().contains("预言次日在渡口应验"), writer.getStoryDigest());
        assertTrue(writer.getUserInput().contains("寄信人身份在第 12 章才揭晓"));
        assertEquals(CreationMode.STANDARD, snapshot.effectiveMode());
    }

    private static String fact(String kind, String subject) {
        return "{\"kind\":\"" + kind + "\",\"subject\":\"" + subject
                + "\",\"detail\":\"细节\",\"evidence\":{\"paragraph\":1,\"start\":0,\"end\":2,\"quote\":\"引文\"}}";
    }

    private static String stateJson(String... facts) {
        return "{\"schemaVersion\":1,\"storyTime\":\"第一天\",\"summary\":\"摘要。\",\"facts\":["
                + String.join(",", facts) + "]}";
    }

    private static ChapterInput reviewChapter(int ordinal, String state) {
        return new ChapterInput(ordinal, 100L + ordinal, 1, null, null, 2500, 2400,
                "第" + ordinal + "章", "目标", "转折", "第一天", "正文内容", state);
    }

    @Test
    void foreshadowOpenedInVolumeOneIsFlaggedAloneAndClearedWhenResolvedInVolumeTwo() {
        var volumeOne = List.of(reviewChapter(1, stateJson(fact("FORESHADOW_OPEN", "神秘来信"))),
                reviewChapter(2, stateJson()));
        var volumeOneIssues = BookVolumeReviewService.deterministicIssues(
                new com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper.Row(1L, 8L, RUN_ID, 12L, null,
                        1, 2, true, "AUTHOR", null, null, "DONE", 1, "fp", "[]", null, null, null,
                        Instant.now(), Instant.now()),
                volumeOne);
        var open = volumeOneIssues.stream().filter(i -> "FORESHADOW".equals(i.kind())).toList();
        assertEquals(1, open.size());
        assertEquals("WARNING", open.get(0).severity());
        assertEquals(1, open.get(0).chapterOrdinal());

        var spanBothVolumes = List.of(
                reviewChapter(1, stateJson(fact("FORESHADOW_OPEN", "神秘来信"))),
                reviewChapter(2, stateJson()),
                reviewChapter(3, stateJson(fact("FORESHADOW_ADVANCE", "神秘来信"))),
                reviewChapter(4, stateJson(fact("FORESHADOW_RESOLVED", "神秘来信"))));
        var spanIssues = BookVolumeReviewService.deterministicIssues(
                new com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper.Row(2L, 8L, RUN_ID, 12L, null,
                        1, 4, true, "AUTHOR", null, null, "DONE", 1, "fp", "[]", null, null, null,
                        Instant.now(), Instant.now()),
                spanBothVolumes);
        assertTrue(spanIssues.stream().noneMatch(i -> "FORESHADOW".equals(i.kind())),
                spanIssues.toString());
    }
}
