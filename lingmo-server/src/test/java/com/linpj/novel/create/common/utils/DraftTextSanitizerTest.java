package com.linpj.novel.create.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 生成结果出口清洗：内部标记不得进入正文或 SSE 流 */
class DraftTextSanitizerTest {

    @Test
    void stripsInlineAndMultilineHtmlComments() {
        assertEquals("正文之后", DraftTextSanitizer.clean("正文<!--plot: 伏笔 -->之后"));
        assertEquals("前后", DraftTextSanitizer.clean("前<!--plot:\n多行\n标记-->后"));
    }

    @Test
    void stripsMarkdownHeadingAndStandaloneEmphasis() {
        String cleaned = DraftTextSanitizer.clean("# 第一章　潮汐与邮筒\n正文\n*致——还在等的人*");
        assertEquals("正文\n致——还在等的人", cleaned.replace("\r", ""));
    }

    @Test
    void unwrapsInlineEmphasisNotJustStandaloneLines() {
        assertEquals("右下角写着：致——还在等的人。没有署名",
                DraftTextSanitizer.clean("右下角写着：*致——还在等的人。*没有署名"));
    }

    @Test
    void keepsOrdinaryProseUntouched() {
        assertEquals("夜色渐沉，海风未停。", DraftTextSanitizer.clean("夜色渐沉，海风未停。"));
    }

    @Test
    void cleanPreservesWikiCitationsForStorage() {
        // 存储层保留数字 [wiki:id] 供展示层解析为 CiteMark；伪造的非数字 [wiki:slug] 直接剔除
        assertEquals("他走进青云宗[wiki:12]。", DraftTextSanitizer.clean("他走进青云宗[wiki:12]。"));
        assertEquals("铜铃和青云宗[wiki:12]", DraftTextSanitizer.clean("铜铃[wiki:copper_bell]和青云宗[wiki:12]"));
    }

    @Test
    void stripCitationsRemovesWikiMarkersForPlainTextExits() {
        assertEquals("他走进青云宗。", DraftTextSanitizer.stripCitations("他走进青云宗[wiki:12]。"));
        assertEquals("铜铃和青云宗", DraftTextSanitizer.stripCitations("铜铃[wiki:copper_bell]和青云宗[wiki:12]"));
        assertEquals("他走进青云宗。", ChapterText.plainText("他走进青云宗[wiki:12]。"));
        assertEquals("普通正文", ChapterText.plainText("普通正文"));
    }

    @Test
    void unclosedCommentTailNeverLeaks() {
        assertEquals("正文", DraftTextSanitizer.clean("正文<!--plot: 未完成的标记"));
    }

    @Test
    void streamFilterHoldsSplitCommentUntilItCloses() {
        DraftStreamSanitizer filter = new DraftStreamSanitizer();
        assertEquals("正文", filter.push("正文<!--plot: 秘密"));
        assertEquals("之后", filter.push("-->之后"));
        assertEquals("", filter.flush());
    }
}
