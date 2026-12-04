package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.mapper.novel.BookChapterExecutionMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookRunRevisionMapper;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent.ChapterCard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookCandidateReuseTest {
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
