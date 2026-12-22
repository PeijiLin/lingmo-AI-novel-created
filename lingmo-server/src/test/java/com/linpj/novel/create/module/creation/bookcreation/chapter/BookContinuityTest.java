package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.google.gson.JsonParser;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity.*;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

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
    void unresolvedReportMarksEveryCheckUnknownForAuthorAdjudication() {
        // QA D2 回归：抽取结果不可核验时兜底报告必须让全部判定落 UNKNOWN（可裁定），且整体未通过
        var checks = checks(card, List.of("寄信人身份第 8 章揭晓"));
        assertFalse(checks.isEmpty());

        var report = unresolvedReport(card, checks, "连续性抽取结果缺少可验证的状态或证据");

        assertFalse(report.passed());
        assertEquals(checks.size(), report.checks().size());
        assertTrue(report.checks().stream().allMatch(x -> x.verdict() == Verdict.UNKNOWN && !x.adjudicated()));
        assertTrue(report.checks().stream().allMatch(x -> checks.stream().anyMatch(c -> c.id().equals(x.checkId()))));
        assertFalse(report.warnings().isEmpty());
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
    void multiLineQuotesMatchAfterParagraphSeparatorNormalization() {
        // M14 联调发现：终端指令/公文类正文自然被模型整块引用（含换行）——归一化后仍应算有效证据
        String multiline = """
                终端屏幕上挂着一行调档指令：

                编号：M14
                事由：内部核验
                操作员：———

                操作员后面是空的。他没遇到过。
                """;
        String body = "他凑近屏幕。\n\n" + multiline + "\n\n他把这当成时钟的一次停摆。";
        var checks = checks(card, List.of());
        var draft = new Draft("系统自动调档", List.of(new Fact("KNOWLEDGE", "林砚", "看到自动调档指令",
                "终端屏幕上挂着一行调档指令：\n\n编号：M14\n事由：内部核验\n操作员：———")),
                List.of(new Judgment(checks.get(0).id(), "PRESENT", "转折发生", "他把这当成时钟的一次停摆。")));
        var report = validate(8, card, checks, body, draft);
        assertTrue(report.passed());
        var verified = report.facts().get(0);
        assertEquals("KNOWLEDGE", verified.kind());
        // 段落号按归一化位置定位：他凑近屏幕=1，指令块=2
        assertEquals(2, verified.evidence().paragraph());
        assertTrue(verified.evidence().quote().contains("\n"));
    }

    @Test
    void multiLineQuotesStillRequireUniqueAndVerbatimMatch() {
        String repeated = "编号：M14\n操作员：空";
        String body = repeated + "\n\n中间一段。\n\n" + repeated;
        var checks = checks(card, List.of());
        // 重复出现 → 无证据（validate 拒绝）
        assertThrows(IllegalArgumentException.class, () -> validate(8, card, checks, body, new Draft("摘要",
                List.of(new Fact("KNOWLEDGE", "a", "b", repeated)), List.of())));
        // 内容不符（编造跨行引文）→ 无证据
        assertThrows(IllegalArgumentException.class, () -> validate(8, card, checks, body, new Draft("摘要",
                List.of(new Fact("KNOWLEDGE", "a", "b", "完全不存在的引文\n另一行")), List.of())));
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
