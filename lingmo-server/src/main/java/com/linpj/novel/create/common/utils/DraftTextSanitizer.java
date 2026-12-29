package com.linpj.novel.create.common.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 生成结果出口清洗：把 AI 正文里的内部标记转成读者可见的干净文本。
 *
 * <p>只做保守处理：HTML 注释（含伏笔标记）整体删除、行首 Markdown 标题标记剥离、
 * 独立成行的强调标记拆包。普通正文（包括书名号、破折号、星号在句中出现）保持不变。
 *
 * @author HL
 */
public final class DraftTextSanitizer {

    /** HTMLCOMMENT */
    private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    /** HEADING */
    private static final Pattern HEADING = Pattern.compile("^\\s{0,3}#{1,6}\\s+");
    /** QUOTE */
    private static final Pattern QUOTE = Pattern.compile("^\\s{0,3}>\\s?");
    /** RULE */
    private static final Pattern RULE = Pattern.compile("^\\s{0,3}-{3,}\\s*$");
    /** STRONG */
    private static final Pattern STRONG = Pattern.compile("\\*\\*([^*]+?)\\*\\*");
    /** EMPHASISSTAR */
    private static final Pattern EMPHASIS_STAR = Pattern.compile("\\*([^*\\n]+?)\\*");
    /** CHAPTERTITLE */
    private static final Pattern CHAPTER_TITLE =
            Pattern.compile("^第[一二三四五六七八九十百千零〇两0-9]+[章节回卷部篇].{0,30}$");

    /** P4 引文标记：存储层仅保留数字页 id，纯文本出口剥离全部 [wiki:...]（含模型幻觉 slug）。 */
    private static final Pattern WIKI_CITATION = Pattern.compile("\\[wiki:[^\\]\\r\\n]+\\]");
    /** 模型误吐的非数字 [wiki:slug] 伪标记（无法映射到正典页 id），入库前直接剔除。 */
    private static final Pattern INVALID_WIKI_CITATION = Pattern.compile("\\[wiki:(?!\\d+\\])[^\\]\\r\\n]+\\]");

    private DraftTextSanitizer() {
    }

    /** 剥离 [wiki:id] 引文标记（发布/阅读/RAG 等纯文本出口专用；clean() 本身保留标记）。 */
    public static String stripCitations(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return WIKI_CITATION.matcher(text).replaceAll("");
    }

    /** 清理 */
    public static String clean(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return INVALID_WIKI_CITATION.matcher(stripMarkdown(stripComments(text), text)).replaceAll("");
    }

    /** 只删 HTML 注释（含流式中的半截），供结构化解析共用；不剥 Markdown 标记。 */
    public static String stripComments(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return stripIncompleteComment(HTML_COMMENT.matcher(text).replaceAll(""));
    }

    /** 半截注释（流式中常见）直接丢弃尾部，绝不泄漏给读者。 */
    private static String stripIncompleteComment(String text) {
        int start = text.lastIndexOf("<!--");
        if (start >= 0 && text.indexOf("-->", start) < 0) {
            return text.substring(0, start);
        }
        for (int i = text.length() - 1, n = 0; i >= 0 && n < 3; i -= 1, n += 1) {
            if (text.charAt(i) == '<') {
                String tail = text.substring(i);
                if ("<".equals(tail) || "<!".equals(tail) || "<!-".equals(tail)) {
                    return text.substring(0, i);
                }
                break;
            }
        }
        return text;
    }

    /** stripMarkdown */
    private static String stripMarkdown(String cleaned, String original) {
        String[] lines = cleaned.split("\\R", -1);
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (RULE.matcher(line).matches()) {
                // 独立分隔线在纯文本出口不保留符号（保留一个空行）
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                continue;
            }
            String stripped = QUOTE.matcher(line).replaceFirst("");
            stripped = HEADING.matcher(stripped).replaceFirst("");
            stripped = STRONG.matcher(stripped).replaceAll("$1");
            stripped = EMPHASIS_STAR.matcher(stripped).replaceAll("$1");
            // 章节标题在 Outline 里单独存：正文里重复的标题行直接丢弃
            if (!stripped.equals(line) && CHAPTER_TITLE.matcher(stripped.trim()).matches()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(stripped);
        }
        if (original.endsWith("\n") || original.endsWith("\r")) {
            sb.append('\n');
        }
        return sb.toString();
    }
}
