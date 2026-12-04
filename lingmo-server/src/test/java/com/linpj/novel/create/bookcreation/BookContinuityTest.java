package com.linpj.novel.create.bookcreation;

import com.google.gson.JsonParser;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent.ChapterCard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static com.linpj.novel.create.bookcreation.BookContinuity.*;

class BookContinuityTest {
    private final ChapterCard card = new ChapterCard(UUID.randomUUID(), "渡口", "查信", "获得邮戳", 1500, "第2天");
    private final String text = "她撕开信封。\n\n寄信人是老周。她盯着红色邮戳。";

    @Test
    void preRevealChapterBlocksAndAttachesVerifiedParagraphEvidence() {
        var checks = checks(card, List.of("寄信人身份第八章揭晓"));
        assertEquals(8, checks.get(0).revealOrdinal());
        var report = validate(7, card, checks, text, new Draft("打开信件", List.of(),
                List.of(new Judgment(checks.get(0).id(), "PRESENT", "明确揭晓", "寄信人是老周。"),
                        new Judgment(checks.get(1).id(), "PRESENT", "获得邮戳", "她盯着红色邮戳。"))));
        assertFalse(report.passed());
        var issue = report.checks().get(0);
        assertEquals(Verdict.CONFLICT, issue.verdict());
        assertEquals(2, issue.evidence().paragraph());
        assertEquals("寄信人是老周。", text.substring(issue.evidence().start(), issue.evidence().end()));
    }

    @Test
    void inventedQuotesAndMissingRequiredEventsCannotPass() {
        var checks = checks(card, List.of("寄信人身份第 8 章揭晓"));
        var report = validate(8, card, checks, text, new Draft("打开信件", List.of(),
                List.of(new Judgment(checks.get(0).id(), "PRESENT", "已揭晓", "不存在的引文"))));
        assertFalse(report.passed());
        assertTrue(report.checks().stream().allMatch(x -> x.verdict() == Verdict.UNKNOWN));
    }

    @Test
    void extractsVerifiedStateAndWarnsForWordCountWithoutBlocking() {
        var checks = checks(card, List.of("寄信人身份第8章揭晓"));
        var report = validate(8, card, checks, text, new Draft("打开信件",
                List.of(new Fact("KNOWLEDGE", "她", "得知寄信人身份", "寄信人是老周。")),
                List.of(new Judgment(checks.get(0).id(), "PRESENT", "", "寄信人是老周。"),
                        new Judgment(checks.get(1).id(), "PRESENT", "", "她盯着红色邮戳。"))));
        assertTrue(report.passed());
        assertEquals("第2天", report.storyTime());
        assertEquals("KNOWLEDGE", report.facts().get(0).kind());
        assertFalse(report.warnings().isEmpty());
    }

    @Test
    void flashbackExcludesLaterStoryFactsEvenIfAlreadyRead() {
        assertFalse(reaches("第2天", "第5天"));
        assertTrue(reaches("第5天", "第2天"));
        assertFalse(reaches("1999-02-03", "2001-01-01"));
        assertFalse(reaches("少年期", "十年后"));
    }

    @Test
    void forbiddenRevealInAnExplicitChapterIsNotParsedAsRequired() {
        var checks = checks(card, List.of("寄信人身份第八章不得揭晓"));
        assertEquals(Kind.LOCKED, checks.get(0).kind());
        var report = validate(8, card, checks, text, new Draft("打开信件", List.of(),
                List.of(new Judgment(checks.get(0).id(), "CONFLICT", "明确违背禁揭", "寄信人是老周。"),
                        new Judgment(checks.get(1).id(), "PRESENT", "", "她盯着红色邮戳。"))));
        assertFalse(report.passed());
        assertEquals(Verdict.CONFLICT, report.checks().get(0).verdict());
    }

    @Test
    void knownEarlierFactsKeepStoryOrderAndUnverifiedAdoptedTextIsNotIncluded() {
        var current = new ChapterCard(card.chapterKey(), "渡口", "查信", "获得邮戳", 1500, "第6天");
        var fifth = prior(1, "第5天", "角色到了渡口B");
        var second = prior(2, "第2天", "角色还在小镇A");
        var later = prior(3, "第7天", "角色将在海上");
        var snapshot = new BookCreationSnapshot(1, 1, 1, 1, 1, current.chapterKey(), 4, 1, current, null, null,
                null, null, List.of(), "", List.of(new BookCreationSnapshot.PriorDraft(8, 1, 1, "旧稿", "未定时的正文")),
                List.of(), List.of(fifth, second, later), null, List.of(), false);

        String context = snapshot.extractionContext();

        assertTrue(context.indexOf("角色还在小镇A") >= 0);
        assertTrue(context.indexOf("角色还在小镇A") < context.indexOf("角色到了渡口B"));
        assertFalse(context.contains("角色将在海上"));
        assertFalse(context.contains("未定时的正文"));
        assertTrue(snapshot.hasPriorContinuity());
    }

    @Test
    void relativeDayAfterAFlashbackDoesNotImportAnOlderRelativeLabel() {
        var current = new ChapterCard(card.chapterKey(), "渡口", "查信", "获得邮戳", 1500, "次日");
        var snapshot = new BookCreationSnapshot(1, 1, 1, 1, 1, current.chapterKey(), 3, 1, current, null, null,
                null, null, List.of(), "", List.of(new BookCreationSnapshot.PriorDraft(8, 1, 1, "旧稿", "未定时的正文")),
                List.of(), List.of(prior(1, "次日", "倒叙之前读到的未来"), prior(2, "第2天", "最近的倒叙")),
                null, List.of(), false);

        assertTrue(snapshot.extractionContext().contains("最近的倒叙"));
        assertFalse(snapshot.extractionContext().contains("倒叙之前读到的未来"));
        assertFalse(snapshot.extractionContext().contains("未定时的正文"));
    }

    private static BookCreationSnapshot.PriorCandidate prior(int ordinal, String time, String excerpt) {
        var state = JsonParser.parseString("{\"schemaVersion\":1,\"summary\":\"已核实\",\"facts\":[]}");
        return new BookCreationSnapshot.PriorCandidate(ordinal, UUID.randomUUID(), ordinal, 1, ordinal, excerpt, state, time);
    }
}
