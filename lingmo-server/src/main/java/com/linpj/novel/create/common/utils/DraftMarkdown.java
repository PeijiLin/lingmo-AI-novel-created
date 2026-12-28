package com.linpj.novel.create.common.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 正文最小格式解析（P0b）：整书采纳章与单章主动生成产出同一结构。
 *
 * <p>规则与前端 {@code utils/tiptap.ts} 完全同源，共享样例
 * {@code shared/format-cases.json} 由 Vitest 与 JUnit 双侧断言，改规则必须两边同时通过。
 *
 * <p>只识别五类：行首 {@code ## } → heading(H2)、{@code **粗**}、{@code *斜*}、
 * 行首 {@code > } → blockquote（连续行合并）、独立行 {@code ---} → horizontalRule。
 * 顺序固定：删注释 → 丢重复章节标题行 → 块级 → 行内。
 *
 * @author HL
 */
public final class DraftMarkdown {

    /** HEADING */
    private static final Pattern HEADING = Pattern.compile("^\\s{0,3}#{1,6}\\s+(.*)$");
    /** QUOTE */
    private static final Pattern QUOTE = Pattern.compile("^\\s{0,3}>\\s?(.*)$");
    /** RULE */
    private static final Pattern RULE = Pattern.compile("^\\s{0,3}-{3,}\\s*$");
    /** CHAPTERTITLE */
    private static final Pattern CHAPTER_TITLE =
            Pattern.compile("^第[一二三四五六七八九十百千零〇两0-9]+[章节回卷部篇].{0,30}$");
    /** HEADINGMARK */
    private static final Pattern HEADING_MARK = Pattern.compile("^\\s{0,3}#{1,6}\\s+");
    /** STRONG */
    private static final Pattern STRONG = Pattern.compile("\\*\\*([^*]+?)\\*\\*");
    /** EMPHASIS */
    private static final Pattern EMPHASIS = Pattern.compile("\\*([^*\\n]+?)\\*");

    private DraftMarkdown() {
    }

    /** 正文 → Tiptap 文档（Map 结构，可直接 JsonUtil.toJson 落库）。 */
    public static Map<String, Object> document(String text) {
        String cleaned = DraftTextSanitizer.stripComments(text == null ? "" : text);
        List<Map<String, Object>> content = new ArrayList<>();
        List<Map<String, Object>> quote = null;

        for (String raw : cleaned.split("\\R", -1)) {
            String line = raw.replaceAll("[ \\t]+", " ").trim();
            if (line.isEmpty()) {
                if (quote != null) {
                    content.add(blockquote(quote));
                    quote = null;
                }
                continue;
            }
            String plain = plainLine(line);
            if (!plain.equals(line) && CHAPTER_TITLE.matcher(plain.trim()).matches()) {
                continue;
            }
            if (RULE.matcher(line).matches()) {
                if (quote != null) {
                    content.add(blockquote(quote));
                    quote = null;
                }
                content.add(Map.of("type", "horizontalRule"));
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                if (quote != null) {
                    content.add(blockquote(quote));
                    quote = null;
                }
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("type", "heading");
                node.put("attrs", Map.of("level", 2));
                node.put("content", inline(heading.group(1).trim()));
                content.add(node);
                continue;
            }
            Matcher quoted = QUOTE.matcher(line);
            if (quoted.matches()) {
                if (quote == null) {
                    quote = new ArrayList<>();
                }
                quote.add(paragraph(inline(quoted.group(1).trim())));
                continue;
            }
            if (quote != null) {
                content.add(blockquote(quote));
                quote = null;
            }
            content.add(paragraph(inline(line)));
        }
        if (quote != null) {
            content.add(blockquote(quote));
        }

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", "doc");
        doc.put("content", content);
        return doc;
    }

    /**
     * 行内解析：text / bold / italic 节点序列。
     * 未闭合标记按字面保留；{@code **} 优先于 {@code *}；粗体内可嵌套斜体。
     */
    public static List<Map<String, Object>> inline(String text) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return nodes;
        }
        StringBuilder buffer = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) == '*') {
                boolean bold = i + 1 < text.length() && text.charAt(i + 1) == '*';
                int marker = bold ? 2 : 1;
                int start = i + marker;
                int close = findClosing(text, start, bold);
                if (close > start) {
                    List<Map<String, Object>> children = inline(text.substring(start, close));
                    flush(buffer, nodes);
                    Map<String, Object> mark = Map.of("type", bold ? "bold" : "italic");
                    for (Map<String, Object> child : children) {
                        nodes.add(withMark(child, mark));
                    }
                    i = close + marker;
                    continue;
                }
            }
            buffer.append(text.charAt(i));
            i++;
        }
        flush(buffer, nodes);
        return nodes;
    }

    /** 查找Closing */
    private static int findClosing(String text, int from, boolean bold) {
        for (int i = from; i < text.length(); i++) {
            if (text.charAt(i) != '*') {
                continue;
            }
            boolean doubled = i + 1 < text.length() && text.charAt(i + 1) == '*';
            if (bold && doubled) {
                return i;
            }
            if (!bold && !doubled) {
                return i;
            }
            if (!bold && doubled) {
                i++;
            }
        }
        return -1;
    }

    /** 标记 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withMark(Map<String, Object> child, Map<String, Object> mark) {
        Map<String, Object> copy = new LinkedHashMap<>(child);
        List<Map<String, Object>> marks = new ArrayList<>();
        Object existing = copy.get("marks");
        if (existing instanceof List<?> list) {
            for (Object item : list) {
                marks.add((Map<String, Object>) item);
            }
        }
        String type = String.valueOf(mark.get("type"));
        boolean has = marks.stream().anyMatch(item -> type.equals(String.valueOf(item.get("type"))));
        if (!has) {
            marks.add(mark);
        }
        copy.put("marks", marks);
        return copy;
    }

    /** flush */
    private static void flush(StringBuilder buffer, List<Map<String, Object>> nodes) {
        if (buffer.length() == 0) {
            return;
        }
        nodes.add(Map.of("type", "text", "text", buffer.toString()));
        buffer.setLength(0);
    }

    /** 段落 */
    private static Map<String, Object> paragraph(List<Map<String, Object>> content) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "paragraph");
        node.put("content", content);
        return node;
    }

    /** blockquote */
    private static Map<String, Object> blockquote(List<Map<String, Object>> content) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "blockquote");
        node.put("content", content);
        return node;
    }

    /** 普通行 */
    private static String plainLine(String line) {
        String out = line.replaceFirst("^\\s{0,3}>\\s?", "");
        out = HEADING_MARK.matcher(out).replaceFirst("");
        out = STRONG.matcher(out).replaceAll("$1");
        return EMPHASIS.matcher(out).replaceAll("$1");
    }
}
