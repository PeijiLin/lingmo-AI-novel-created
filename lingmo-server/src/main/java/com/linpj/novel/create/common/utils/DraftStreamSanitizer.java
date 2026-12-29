package com.linpj.novel.create.common.utils;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 流式正文过滤器：跨 chunk 的 {@code <!--...-->} 与 {@code <think>...</think>} 不能半截漏给客户端。
 *
 * <p>完整注释与思考块直接删除；尚未闭合的标签前缀留在缓冲区等待后续 chunk；
 * 流结束时由 {@link #flush()} 做最后一次清洗后放行残余文本。
 *
 * @author HL
 */
public final class DraftStreamSanitizer {

    /** COMPLETECOMMENT */
    private static final Pattern COMPLETE_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    /** COMPLETETHINK */
    private static final Pattern COMPLETE_THINK = Pattern.compile("<think>.*?</think>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    /** UNCLOSED_COMMENT */
    private static final Pattern UNCLOSED_COMMENT = Pattern.compile("<!--.*$", Pattern.DOTALL);
    /** UNCLOSED_THINK */
    private static final Pattern UNCLOSED_THINK = Pattern.compile("<think>.*$",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    /** 待处理 */
    private final StringBuilder pending = new StringBuilder();

    /** @return 本 chunk 可以安全转发的文本（可能为空） */
    public String push(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        pending.append(chunk);
        String text = stripCompleteTags(pending.toString());
        int hold = holdIndex(text);
        String safe = text.substring(0, hold);
        pending.setLength(0);
        pending.append(text, hold, text.length());
        return DraftTextSanitizer.clean(safe);
    }

    /** 流结束时放行残余（未闭合的注释/思考前缀会被剥离丢掉）。 */
    public String flush() {
        String text = stripCompleteTags(pending.toString());
        text = UNCLOSED_THINK.matcher(text).replaceAll("");
        text = UNCLOSED_COMMENT.matcher(text).replaceAll("");
        int prefixHold = trailingTagPrefixIndex(text);
        if (prefixHold < text.length()) {
            text = text.substring(0, prefixHold);
        }
        String tail = DraftTextSanitizer.clean(text);
        pending.setLength(0);
        return tail;
    }

    /** 重置流式过滤状态（修订轮次切换时清空未闭合的标签残留，避免污染下一轮正文） */
    public void reset() {
        pending.setLength(0);
    }

    /** 剥离完整的注释块与思考标签块 */
    private static String stripCompleteTags(String text) {
        String out = COMPLETE_COMMENT.matcher(text).replaceAll("");
        return COMPLETE_THINK.matcher(out).replaceAll("");
    }

    /** hold索引 */
    private static int holdIndex(String text) {
        int hold = text.length();
        int commentStart = text.lastIndexOf("<!--");
        if (commentStart >= 0 && text.indexOf("-->", commentStart) < 0) {
            hold = Math.min(hold, commentStart);
        }
        String lower = text.toLowerCase(Locale.ROOT);
        int thinkStart = lower.lastIndexOf("<think>");
        if (thinkStart >= 0 && lower.indexOf("</think>", thinkStart) < 0) {
            hold = Math.min(hold, thinkStart);
        }
        hold = Math.min(hold, trailingTagPrefixIndex(text));
        return hold;
    }

    /** 检查尾部是否命中半截标签前缀（如 &lt;、&lt;!、&lt;!-、&lt;t..&lt;think） */
    private static int trailingTagPrefixIndex(String text) {
        int limit = Math.min(text.length(), 6);
        for (int i = text.length() - 1, n = 0; i >= 0 && n < limit; i -= 1, n += 1) {
            if (text.charAt(i) == '<') {
                String tail = text.substring(i).toLowerCase(Locale.ROOT);
                if ("<!--".startsWith(tail) || "<think>".startsWith(tail)) {
                    return i;
                }
                break;
            }
        }
        return text.length();
    }
}
