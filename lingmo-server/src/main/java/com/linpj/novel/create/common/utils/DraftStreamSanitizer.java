package com.linpj.novel.create.common.utils;

import java.util.regex.Pattern;

/**
 * 流式正文过滤器：跨 chunk 的 {@code <!--...-->} 不能半截漏给客户端。
 *
 * <p>完整注释直接删除；尚未闭合的注释前缀留在缓冲区等待后续 chunk；
 * 流结束时由 {@link #flush()} 做最后一次清洗后放行残余文本。
 *
 * @author HL
 */
public final class DraftStreamSanitizer {

    /** COMPLETECOMMENT */
    private static final Pattern COMPLETE_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    /** 待处理 */
    private final StringBuilder pending = new StringBuilder();

    /** @return 本 chunk 可以安全转发的文本（可能为空） */
    public String push(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        pending.append(chunk);
        String text = COMPLETE_COMMENT.matcher(pending.toString()).replaceAll("");
        int hold = holdIndex(text);
        String safe = text.substring(0, hold);
        pending.setLength(0);
        pending.append(text, hold, text.length());
        return DraftTextSanitizer.clean(safe);
    }

    /** 流结束时放行残余（未闭合的注释前缀会被 clean 丢掉）。 */
    public String flush() {
        String tail = DraftTextSanitizer.clean(pending.toString());
        pending.setLength(0);
        return tail;
    }

    /** hold索引 */
    private static int holdIndex(String text) {
        int start = text.lastIndexOf("<!--");
        if (start >= 0 && text.indexOf("-->", start) < 0) {
            return start;
        }
        for (int i = text.length() - 1, n = 0; i >= 0 && n < 3; i -= 1, n += 1) {
            if (text.charAt(i) == '<') {
                String tail = text.substring(i);
                if ("<".equals(tail) || "<!".equals(tail) || "<!-".equals(tail)) {
                    return i;
                }
                break;
            }
        }
        return text.length();
    }
}
