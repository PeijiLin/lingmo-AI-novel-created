package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/** 书籍连续性类 */
public final class BookContinuity {
    /** VERSION */
    private static final int VERSION = 1;
    /** NUMBER */
    private static final String NUMBER = "[0-9零〇一二两三四五六七八九十百]+";
    /** REVEAL */
    private static final Pattern REVEAL = Pattern.compile("第\\s*(" + NUMBER
            + ")\\s*章(\\s*(?:才|方可|才能|首次|正式|必须|要)?\\s*)(?:揭晓|揭示|揭露|公开)");
    /** DAY */
    private static final Pattern DAY = Pattern.compile("第\\s*(" + NUMBER + ")\\s*[天日]");
    /** FORWARD */
    private static final Pattern FORWARD = Pattern.compile("^(次日|翌日|次晨|翌晨|随后|翌晚|当天)(?:$|[，,白天傍晚早上午中下夜].*)");
    /** FACTKINDS集合 */
    private static final Set<String> FACT_KINDS = Set.of(
            "LOCATION", "KNOWLEDGE", "EVENT", "FORESHADOW_OPEN", "FORESHADOW_ADVANCE", "FORESHADOW_RESOLVED");

    private BookContinuity() {}

    /** 类别枚举 */
    public enum Kind { LOCKED, REVEAL, REQUIRED_EVENT, PRIOR_STATE }
    /** 裁决枚举 */
    public enum Verdict { PASS, CONFLICT, UNKNOWN }

    /** 检查记录类 */
    public record Check(String id, Kind kind, String description, Integer revealOrdinal, boolean requiredAtReveal) {}
    /** 草稿记录类 */
    public record Draft(String summary, List<Fact> facts, List<Judgment> judgments) {}
    /** 事实记录类 */
    public record Fact(String kind, String subject, String detail, String quote) {}
    /** Judgment记录类 */
    public record Judgment(String checkId, String observation, String reason, String quote) {}
    /** 证据记录类 */
    public record Evidence(int paragraph, int start, int end, String quote) {}
    /** 已校验事实记录类 */
    public record VerifiedFact(String kind, String subject, String detail, Evidence evidence) {}
    /** Finding记录类 */
    public record Finding(String checkId, Kind kind, String description, Verdict verdict, String reason, Evidence evidence,
                          boolean adjudicated, String adjudicationReason) {

        /** 旧构造器兼容：未裁定。 */
        public Finding(String checkId, Kind kind, String description, Verdict verdict, String reason, Evidence evidence) {
            this(checkId, kind, description, verdict, reason, evidence, false, null);
        }

        /** 语义误报裁定后生效的判定（作者对指定候选版本裁定，绑定候选不变）。 */
        public Finding adjudicate(String reason) {
            return new Finding(checkId, kind, description, verdict, reason, evidence, true, reason);
        }
    }
    /** 状态记录类 */
    public record State(int schemaVersion, String storyTime, String summary, List<VerifiedFact> facts) {}
    /** Report记录类 */
    public record Report(String storyTime, String summary, List<VerifiedFact> facts,
                         List<Finding> checks, List<String> warnings) {
        /** 已通过 */
        public boolean passed() {
            return checks.stream().allMatch(check -> check.verdict() == Verdict.PASS || check.adjudicated());
        }

        /** 状态 */
        public State state() {
            return new State(VERSION, storyTime, summary, facts);
        }
    }

    /** 检查 */
    public static List<Check> checks(ChapterCard card, List<String> locked) {
        return checks(card, locked, false);
    }

    /** 检查 */
    public static List<Check> checks(ChapterCard card, List<String> locked, boolean hasPriorState) {
        Map<String, Check> checks = new LinkedHashMap<>();
        for (String text : locked) {
            if (text == null || text.isBlank()) {
                continue;
            }
            var match = REVEAL.matcher(text);
            if (match.find() && !text.matches(".*(?:不得|不能|禁止|严禁|绝不|前不得|必须早于|不迟于).*")) {
                int ordinal = ordinal(match.group(1));
                if (ordinal > 0) {
                    boolean earliestOnly = text.contains("不早于") || match.group(2).matches(".*(?:才能|方可).*");
                    put(checks, Kind.REVEAL, text, ordinal, !earliestOnly);
                    continue;
                }
            }
            put(checks, Kind.LOCKED, text, null, false);
        }
        if (card.plotTurn() != null && !card.plotTurn().isBlank()) {
            put(checks, Kind.REQUIRED_EVENT, card.plotTurn(), null, false);
        }
        if (hasPriorState) {
            put(checks, Kind.PRIOR_STATE, "人物位置与知情、既成事件和伏笔须与故事时间内可用的前序状态一致；正文支持的变化允许通过",
                    null, false);
        }
        return List.copyOf(checks.values());
    }

    /** put */
    private static void put(Map<String, Check> checks, Kind kind, String text, Integer ordinal, boolean required) {
        String id = BookCreationSnapshot.fingerprint(JsonUtil.toJson(List.of(kind.name(), text)));
        checks.putIfAbsent(id, new Check(id, kind, text, ordinal, required));
    }

    /** 校验 */
    public static Report validate(int ordinal, ChapterCard card, List<Check> checks, String body, Draft draft) {
        if (draft == null || !hasText(draft.summary()) || draft.facts() == null || draft.summary().length() > 3000) {
            throw new IllegalArgumentException("连续性结果缺少有效摘要或状态列表");
        }
        List<VerifiedFact> facts = new ArrayList<>();
        for (Fact fact : draft.facts()) {
            var evidence = fact == null ? null : evidence(body, fact.quote());
            if (evidence == null || fact.kind() == null || !FACT_KINDS.contains(fact.kind())
                    || !hasText(fact.subject()) || !hasText(fact.detail())) {
                throw new IllegalArgumentException("连续性变化缺少可核验的正文证据");
            }
            facts.add(new VerifiedFact(fact.kind(), fact.subject(), fact.detail(), evidence));
        }
        Map<String, List<Judgment>> byId = new HashMap<>();
        if (draft.judgments() != null) {
            for (var judgment : draft.judgments()) {
                if (judgment != null && judgment.checkId() != null) {
                    byId.computeIfAbsent(judgment.checkId(), key -> new ArrayList<>()).add(judgment);
                }
            }
        }
        var findings = checks.stream().map(check -> finding(ordinal, check, body, byId.getOrDefault(check.id(), List.of())))
                .toList();
        int words = ChapterText.countWords(body);
        var warnings = Math.abs(words - (long) card.targetWords()) * 5 > card.targetWords()
                ? List.of("字数偏离目标超过 20%（实际 " + words + "，目标 " + card.targetWords() + "）") : List.<String>of();
        return new Report(card.storyTime(), draft.summary().strip(), List.copyOf(facts), findings, warnings);
    }

    /** finding */
    private static Finding finding(int ordinal, Check check, String body, List<Judgment> matches) {
        if (matches.size() != 1 || matches.get(0).observation() == null) {
            return unresolved(check);
        }
        Judgment result = matches.get(0);
        var evidence = evidence(body, result.quote());
        if (hasText(result.quote()) && evidence == null) {
            return unresolved(check);
        }
        String observation = result.observation();
        Verdict verdict = switch (check.kind()) {
            case LOCKED, PRIOR_STATE -> switch (observation) {
                case "PASS" -> hasText(result.reason()) ? Verdict.PASS : Verdict.UNKNOWN;
                case "CONFLICT" -> evidence != null ? Verdict.CONFLICT : Verdict.UNKNOWN;
                default -> Verdict.UNKNOWN;
            };
            case REVEAL, REQUIRED_EVENT -> {
                boolean forbidden = check.kind() == Kind.REVEAL && ordinal < check.revealOrdinal();
                boolean required = check.kind() == Kind.REQUIRED_EVENT
                        || (check.requiredAtReveal() && ordinal == check.revealOrdinal());
                yield switch (observation) {
                    case "PRESENT" -> evidence == null ? Verdict.UNKNOWN : forbidden ? Verdict.CONFLICT : Verdict.PASS;
                    case "ABSENT" -> !hasText(result.reason()) ? Verdict.UNKNOWN : required ? Verdict.CONFLICT : Verdict.PASS;
                    default -> Verdict.UNKNOWN;
                };
            }
        };
        return verdict == Verdict.UNKNOWN ? unresolved(check)
                : new Finding(check.id(), check.kind(), check.description(), verdict, result.reason(), evidence);
    }

    /** unresolved */
    private static Finding unresolved(Check check) {
        return new Finding(check.id(), check.kind(), check.description(), Verdict.UNKNOWN, "缺少可核验的约束判定", null);
    }

    /**
     * 抽取结果不可核验时的兜底报告：全部判定落 UNKNOWN（待作者裁定），
     * 避免提取 FAILED 后重试产生同样的不可核验结果而陷入死局（作者可裁定误报或定向重写）。
     */
    public static Report unresolvedReport(ChapterCard card, List<Check> checks, String reason) {
        var findings = checks.stream().map(BookContinuity::unresolved).toList();
        return new Report(card.storyTime(), "连续性抽取未产生可核验判定，等待作者裁定或重写",
                List.of(), findings, List.of("连续性抽取结果无法核验：" + reason));
    }

    /** 证据 */
    private static Evidence evidence(String body, String quote) {
        if (!hasText(quote)) {
            return null;
        }
        String exact = quote.strip();
        if (exact.isBlank()) {
            return null;
        }
        if (!exact.contains("\n")) {
            int start = body.indexOf(exact);
            if (start < 0 || body.indexOf(exact, start + 1) >= 0) {
                return null;
            }
            int paragraph = 1;
            var lines = Pattern.compile("\\R+\\s*").matcher(body.substring(0, start));
            while (lines.find()) {
                if (lines.start() != 0) {
                    paragraph++;
                }
            }
            return new Evidence(paragraph, start, start + exact.length(), exact);
        }
        // 多行引文（M14 联调发现：模型对终端指令、公文等分段文本自然整块引用）：
        // 分段空白归一化（\R+\s* → 单个换行）后仍须逐字且唯一匹配；start/end 采用归一化文本坐标，
        // 段落号按归一化位置换算，与单行口径一致。归一化后失配或重复出现仍判无证据。
        String normalizedBody = Pattern.compile("\\R+\\s*").matcher(body).replaceAll("\n");
        String normalizedQuote = Pattern.compile("\\R+\\s*").matcher(exact).replaceAll("\n");
        int start = normalizedBody.indexOf(normalizedQuote);
        if (start < 0 || normalizedBody.indexOf(normalizedQuote, start + 1) >= 0 || normalizedQuote.isBlank()) {
            return null;
        }
        int paragraph = 1 + (int) normalizedBody.substring(0, start).chars().filter(c -> c == '\n').count();
        return new Evidence(paragraph, start, start + normalizedQuote.length(), exact);
    }

    /** reaches */
    public static boolean reaches(String current, String earlier) {
        if (!hasText(current) && !hasText(earlier)) {
            return true;
        }
        if (!hasText(current) || !hasText(earlier)) {
            return false;
        }
        if (current.strip().equals(earlier.strip())) {
            return true;
        }
        var currentDay = DAY.matcher(current.strip());
        var earlierDay = DAY.matcher(earlier.strip());
        if (currentDay.matches() && earlierDay.matches()) {
            int now = ordinal(currentDay.group(1));
            int then = ordinal(earlierDay.group(1));
            return then > 0 && now >= then;
        }
        try {
            return !dateTime(current.strip()).isBefore(dateTime(earlier.strip()));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    /** forwardRelative */
    public static boolean forwardRelative(String current) {
        return hasText(current) && FORWARD.matcher(current.strip()).matches();
    }

    /** 已采纳是否可以锚点 */
    public static boolean adoptedCanAnchor(String current, List<BookCreationSnapshot.PriorCandidate> candidates) {
        return !hasText(current) || (forwardRelative(current) && candidates.stream()
                .allMatch(d -> !hasText(d.storyTime()) || forwardRelative(d.storyTime())));
    }

    /** 故事Position */
    public static Long storyPosition(String current, String prior) {
        if (!hasText(current) || !hasText(prior)) {
            return null;
        }
        var earlierDay = DAY.matcher(prior.strip());
        if (DAY.matcher(current.strip()).matches() && earlierDay.matches()) {
            return (long) ordinal(earlierDay.group(1));
        }
        try {
            dateTime(current.strip());
            return dateTime(prior.strip()).toEpochSecond(java.time.ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** 日期时间 */
    private static LocalDateTime dateTime(String value) {
        return value.length() == 10 ? LocalDate.parse(value).atStartOfDay() : LocalDateTime.parse(value);
    }

    /** 序号 */
    private static int ordinal(String text) {
        if (text.matches("[0-9]{1,4}")) {
            return Integer.parseInt(text);
        }
        int total = 0;
        int digit = 0;
        for (char c : text.replace('〇', '零').replace('两', '二').toCharArray()) {
            int value = "零一二三四五六七八九".indexOf(c);
            if (value >= 0) {
                digit = value;
            } else if (c == '十' || c == '百') {
                total += (digit == 0 ? 1 : digit) * (c == '十' ? 10 : 100);
                digit = 0;
            } else {
                return -1;
            }
        }
        return total + digit;
    }

    /** 判断是否拥有文本 */
    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
