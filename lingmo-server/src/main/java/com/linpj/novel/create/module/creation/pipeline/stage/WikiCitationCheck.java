package com.linpj.novel.create.module.creation.pipeline.stage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * P4 引文校验：正文中的 {@code [wiki:{id}]} 标记只能引用注入上下文里出现过的正典页 id。
 * 校验不通过的引用保留在正文里（显式失败，不静默删除），由前端 CiteMark 失败态与轨迹条目呈现。
 */
public final class WikiCitationCheck {

    /** CITATION */
    private static final Pattern CITATION = Pattern.compile("\\[wiki:(\\d+)\\]");

    private WikiCitationCheck() {
    }

    /** cited：按出现顺序去重；invalid：不在上下文集合中的引用 id。 */
    public record Result(List<Long> cited, List<Long> invalid) {
        /** ok */
        public boolean ok() {
            return invalid.isEmpty();
        }
    }

    /** 检查 */
    public static Result check(String text, String... contextTexts) {
        LinkedHashSet<Long> cited = extract(text);
        if (cited.isEmpty()) {
            return new Result(List.of(), List.of());
        }
        Set<Long> allowed = new HashSet<>();
        if (contextTexts != null) {
            for (String contextText : contextTexts) {
                allowed.addAll(extract(contextText));
            }
        }
        List<Long> invalid = new ArrayList<>();
        for (Long id : cited) {
            if (!allowed.contains(id)) {
                invalid.add(id);
            }
        }
        return new Result(List.copyOf(cited), List.copyOf(invalid));
    }

    /** 从一段文本中按出现顺序提取去重的 wiki 引用 id。 */
    public static LinkedHashSet<Long> extract(String text) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        if (text == null || text.isEmpty()) {
            return ids;
        }
        Matcher matcher = CITATION.matcher(text);
        while (matcher.find()) {
            try {
                ids.add(Long.parseLong(matcher.group(1)));
            } catch (NumberFormatException ignored) {
                // 超长数字不构成合法页 id，跳过
            }
        }
        return ids;
    }

    /** CITATION_CHECK 事件载荷（前端轨迹条目与 CiteMark 失败态共用）。 */
    public static Map<String, Object> payload(Result result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("total", result.cited().size());
        payload.put("cited", result.cited());
        payload.put("invalid", result.invalid());
        return payload;
    }
}
