package com.linpj.novel.create.common.utils;

import com.fasterxml.jackson.databind.JsonNode;
import org.postgresql.util.PGobject;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 章节正文的服务端解析、判空和字数口径。 */
public final class ChapterText {
    private static final Pattern WORD = Pattern.compile("[\u3400-\u4dbf\u4e00-\u9fff]|[a-zA-Z0-9]+");
    private static final Pattern EMPTY = Pattern.compile("[\\p{IsWhite_Space}\u200b\ufeff]*");

    private ChapterText() {
    }

    public static int countWords(String text) {
        return text == null ? 0 : (int) WORD.matcher(text).results().count();
    }

    public static boolean isEmpty(String text) {
        return text == null || EMPTY.matcher(text).matches();
    }

    public static String plainText(Object content) {
        if (content instanceof PGobject json) {
            content = json.getValue();
        }
        if (content instanceof JsonNode node) {
            content = node.isTextual() ? node.textValue() : node.toString();
        }
        if (content instanceof String text) {
            String trimmed = text.stripLeading();
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                try {
                    content = JsonUtil.fromJson(trimmed, Object.class);
                } catch (RuntimeException ignored) {
                    return DraftTextSanitizer.stripCitations(DraftTextSanitizer.clean(text));
                }
            } else {
                return DraftTextSanitizer.stripCitations(DraftTextSanitizer.clean(text));
            }
        }
        StringBuilder text = new StringBuilder();
        appendText(content, text);
        return DraftTextSanitizer.stripCitations(DraftTextSanitizer.clean(text.toString())).strip();
    }

    private static void appendText(Object node, StringBuilder text) {
        if (node instanceof List<?> children) {
            children.forEach(child -> appendText(child, text));
        } else if (node instanceof Map<?, ?> element) {
            Object type = element.get("type");
            if ("hardBreak".equals(type)) {
                text.append('\n');
                return;
            }
            appendText(element.get("content"), text);
            if (element.get("text") instanceof String value) {
                text.append(value);
            }
            if ("paragraph".equals(type) || "heading".equals(type) || "codeBlock".equals(type)) {
                text.append('\n');
            }
        } else if (node instanceof String value) {
            text.append(value);
        }
    }
}
