package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.google.gson.JsonParser;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancerTest;

class BookCandidateReuseTest {

    private static String snapshotWithPrior(String excerpt, String continuity) {
        return """
                {"runId":%d,"planId":10,"planVersion":2,"ordinal":2,"lockedConstraints":["守密"],
                 "priorCandidates":[{"id":%d,"revision":1,"snapshotId":%d,"ordinal":5,"excerpt":%s,"continuity":%s}]}
                """.formatted(1, 19, 29, excerpt == null ? "null" : "\"" + excerpt + "\"",
                continuity == null ? "null" : continuity);
    }

    private static String successorWithPrior(String excerpt, String continuity) {
        return """
                {"runId":2,"planId":11,"planVersion":1,"ordinal":2,"lockedConstraints":["守密"],
                 "priorCandidates":[{"id":80,"revision":1,"snapshotId":90,"ordinal":5,"excerpt":%s,"continuity":%s}]}
                """.formatted(excerpt == null ? "null" : "\"" + excerpt + "\"",
                continuity == null ? "null" : continuity);
    }

    private static final String STATE_V1 = """
            {"schemaVersion":1,"storyTime":"第一夜","summary":"林晚收到第一封信，预言次日应验。",
             "facts":[{"kind":"EVENT","subject":"第一封信","detail":"预言在值班室应验","evidence":{"paragraph":2,"start":10,"end":20,"quote":"旧引文"}},
                      {"kind":"LOCATION","subject":"林晚","detail":"值班编辑室","evidence":{"paragraph":3,"start":0,"end":5,"quote":"旧引文二"}}]}
            """;

    private static final String STATE_V1_POLISHED = """
            {"schemaVersion":1,"storyTime":"第一夜","summary":"林晚收到第一封信，预言次日应验。",
             "facts":[{"kind":"LOCATION","subject":"林晚","detail":"值班编辑室","evidence":{"paragraph":4,"start":3,"end":9,"quote":"新引文二"}},
                      {"kind":"EVENT","subject":"第一封信","detail":"预言在值班室应验","evidence":{"paragraph":1,"start":0,"end":7,"quote":"新引文"}}]}
            """;

    @Test
    void polishOnlyPredecessorChangeStillReusesWhenContinuityStateMatches() {
        var linked = Map.of(80L, new BookCandidateReuse.SourceVersion(19L, 1, 29L));
        // 仅润色：尾段与证据引用变了，但 storyTime/summary/事实三元组一致（且顺序变化）→ 等价复用
        assertTrue(BookCandidateReuse.sameInputs(
                snapshotWithPrior("旧润色前尾段", STATE_V1),
                successorWithPrior("新润色后尾段", STATE_V1_POLISHED), linked));
    }

    @Test
    void continuityDivergenceBreaksPolishEquivalence() {
        var linked = Map.of(80L, new BookCandidateReuse.SourceVersion(19L, 1, 29L));
        String otherSummary = STATE_V1_POLISHED.replace("预言次日应验", "预言次日没有应验");
        assertFalse(BookCandidateReuse.sameInputs(
                snapshotWithPrior("旧润色前尾段", STATE_V1),
                successorWithPrior("新润色后尾段", otherSummary), linked));
        String otherDetail = STATE_V1_POLISHED.replace("预言在值班室应验", "预言在天台应验");
        assertFalse(BookCandidateReuse.sameInputs(
                snapshotWithPrior("旧润色前尾段", STATE_V1),
                successorWithPrior("新润色后尾段", otherDetail), linked));
        String otherTime = STATE_V1_POLISHED.replace("第一夜", "第二夜");
        assertFalse(BookCandidateReuse.sameInputs(
                snapshotWithPrior("旧润色前尾段", STATE_V1),
                successorWithPrior("新润色后尾段", otherTime), linked));
    }

    @Test
    void missingContinuityStateKeepsStrictComparisonForPolishedExcerpt() {
        var linked = Map.of(80L, new BookCandidateReuse.SourceVersion(19L, 1, 29L));
        assertFalse(BookCandidateReuse.sameInputs(
                snapshotWithPrior("旧尾段", null),
                successorWithPrior("新尾段", null), linked));
        assertTrue(BookCandidateReuse.sameInputs(
                snapshotWithPrior("同尾段", null),
                successorWithPrior("同尾段", null), linked));
    }

    @Test
    void remapsProvenPredecessorsButKeepsActualInputsInTheComparison() {
        String original = """
                {"runId":1,"planId":10,"planVersion":2,"ordinal":2,"lockedConstraints":["守密"],
                 "priorCandidates":[{"id":19,"revision":3,"snapshotId":29,"excerpt":"原稿"}]}
                """;
        String successor = """
                {"runId":2,"planId":11,"planVersion":1,"ordinal":2,"lockedConstraints":["守密"],
                 "priorCandidates":[{"id":80,"revision":1,"snapshotId":90,"excerpt":"原稿"}]}
                """;
        var linked = Map.of(80L, new BookCandidateReuse.SourceVersion(19L, 3, 29L));
        assertTrue(BookCandidateReuse.sameInputs(original, successor, linked));
        assertFalse(BookCandidateReuse.sameInputs(original, successor, Map.of()));
        assertFalse(BookCandidateReuse.sameInputs(original, successor.replace("守密", "揭晓"), linked));
        assertFalse(BookCandidateReuse.sameInputs(original, successor.replace("原稿", "改稿"), linked));
    }

    @Test
    void reusesOnlyTheUnchangedPrefixAndKeepsItsPreviouslyConfirmedTrial() {
        var runs = mock(BookCreationRunMapper.class);
        var revisions = mock(BookRunRevisionMapper.class);
        var inputs = mock(BookCreationContextService.class);
        var reuse = new BookCandidateReuse(runs, revisions, inputs);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var plan = BookRunAdvancerTest.run("READY", true, null);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(first.toString(), 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "前稿", true, 1600),
                new BookCreationRunMapper.Chapter(second.toString(), 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后稿", true, 1600)));
        when(runs.candidate(31L, first.toString())).thenReturn(new BookCreationRunMapper.Candidate(19, 1, "前稿", null, 17, "old1"));
        when(runs.candidate(31L, second.toString())).thenReturn(new BookCreationRunMapper.Candidate(20, 1, "后稿", null, 18, "old2"));
        mockSnapshots(inputs, first, 5, 17, 27, "保密", "保密", List.of(), List.of());
        mockSnapshots(inputs, second, 6, 18, 28, "保密", "公开",
                List.of(new BookCreationSnapshot.PriorCandidate(19, first, 5, 1, 17, "前稿", null, null)),
                List.of(new BookCreationSnapshot.PriorCandidate(59, first, 5, 1, 27, "前稿", null, null)));
        when(revisions.reuseTask(eq(32L), anyString(), eq("book-chapter:32:" + first + ":1"))).thenReturn(90L);
        when(revisions.reuseResult(90L, 19L)).thenReturn(1);
        when(revisions.reuseCandidate(32L, 90L, 27L, 19L)).thenReturn(59L);
        when(revisions.selectReused(32L, first.toString(), 90L, 59L)).thenReturn(1);
        when(revisions.preserveTrial(32L)).thenReturn(1);

        assertEquals(1, reuse.copyPrefix(plan, 32L, 14L, 5, 6, true));

        verify(revisions).reuseResult(90L, 19L);
        verify(revisions, never()).reuseTask(eq(32L), anyString(), eq("book-chapter:32:" + second + ":1"));
        verify(revisions).preserveTrial(32L);
    }

    @Test
    void polishEquivalenceExtendsTheReusePrefix() {
        var runs = mock(BookCreationRunMapper.class);
        var revisions = mock(BookRunRevisionMapper.class);
        var inputs = mock(BookCreationContextService.class);
        var reuse = new BookCandidateReuse(runs, revisions, inputs);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var plan = BookRunAdvancerTest.run("READY", true, null);
        when(runs.chapters(31L)).thenReturn(List.of(
                new BookCreationRunMapper.Chapter(first.toString(), 5, "READY", 1, 70L, "COMPLETED", null, 19L, 17L, "前稿", true, 1600),
                new BookCreationRunMapper.Chapter(second.toString(), 6, "READY", 1, 71L, "COMPLETED", null, 20L, 18L, "后稿", true, 1600)));
        when(runs.candidate(31L, first.toString())).thenReturn(new BookCreationRunMapper.Candidate(19, 1, "前稿", null, 17, "old1"));
        when(runs.candidate(31L, second.toString())).thenReturn(new BookCreationRunMapper.Candidate(20, 1, "后稿", null, 18, "old2"));
        mockSnapshots(inputs, first, 5, 17, 27, "保密", "保密", List.of(), List.of());
        // 第 6 章的前序（第 5 章候选仅润色）：excerpt 与证据引用已变，连续性 State 等价 → 应继续复用
        mockSnapshots(inputs, second, 6, 18, 28, "保密", "保密",
                List.of(new BookCreationSnapshot.PriorCandidate(19, first, 5, 1, 17, "前稿旧尾", JsonParser.parseString(STATE_V1), null)),
                List.of(new BookCreationSnapshot.PriorCandidate(59, first, 5, 1, 27, "前稿新尾", JsonParser.parseString(STATE_V1_POLISHED), null)));
        when(revisions.reuseTask(eq(32L), anyString(), eq("book-chapter:32:" + first + ":1"))).thenReturn(90L);
        when(revisions.reuseResult(90L, 19L)).thenReturn(1);
        when(revisions.reuseCandidate(32L, 90L, 27L, 19L)).thenReturn(59L);
        when(revisions.selectReused(32L, first.toString(), 90L, 59L)).thenReturn(1);
        when(revisions.reuseTask(eq(32L), anyString(), eq("book-chapter:32:" + second + ":1"))).thenReturn(91L);
        when(revisions.reuseResult(91L, 20L)).thenReturn(1);
        when(revisions.reuseCandidate(32L, 91L, 28L, 20L)).thenReturn(60L);
        when(revisions.selectReused(32L, second.toString(), 91L, 60L)).thenReturn(1);
        when(revisions.preserveTrial(32L)).thenReturn(1);

        assertEquals(2, reuse.copyPrefix(plan, 32L, 14L, 5, 6, true));
        verify(revisions).reuseTask(eq(32L), anyString(), eq("book-chapter:32:" + second + ":1"));
    }

    private static void mockSnapshots(BookCreationContextService inputs, UUID key, int ordinal, long originalId, long targetId,
                                      String before, String after, List<BookCreationSnapshot.PriorCandidate> oldPrefix,
                                      List<BookCreationSnapshot.PriorCandidate> newPrefix) {
        var card = new ChapterCard(key, "渡口", "找船", "夜渡", 1600, null);
        var original = new BookCreationSnapshot(1, 31, 8, 12, 3, key, ordinal, 1, card, null, null, null, null,
                List.of(before), null, List.of(), List.of(), oldPrefix, null, List.of(), false);
        var successor = new BookCreationSnapshot(1, 32, 8, 14, 1, key, ordinal, 1, card, null, null, null, null,
                List.of(after), null, List.of(), List.of(), newPrefix, null, List.of(), false);
        var item = mock(BookChapterExecutionMapper.Item.class);
        when(item.ordinal()).thenReturn(ordinal);
        when(inputs.lockConfirmedItem(32, key)).thenReturn(item);
        when(inputs.freeze(item)).thenReturn(new BookCreationContextService.Frozen(targetId, "new" + (ordinal - 4)));
        when(inputs.load(originalId, "old" + (ordinal - 4), 31, key, 8, 12)).thenReturn(original);
        when(inputs.load(targetId, "new" + (ordinal - 4), 32, key, 8, 14)).thenReturn(successor);
    }
}
