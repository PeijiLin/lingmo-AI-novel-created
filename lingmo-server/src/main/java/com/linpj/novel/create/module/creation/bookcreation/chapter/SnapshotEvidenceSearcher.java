package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.Evidence;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/**
 * A3.3 快照证据检索适配器：在章快照冻结的证据集合内做确定性文本检索。
 *
 * 设计 4.4：进入一章执行前所选材料冻结为不可变证据快照；章内 Agent（L2 主动检索与
 * 兼容 L1 适配）只在本集合取证——不回读最新源，避免混入其他版本。
 *
 * 检索策略（零 embedding 成本，与快照同版本）：
 * - 关键词命中：查询词在证据文本中加权命中（标题/正文加权、命中数排序）；
 * - 集合外/缺副本的语义由调用侧表达（EVIDENCE_OUT_OF_SCOPE / SNAPSHOT_CONTENT_MISSING）；
 * - 结果携带来源版本（sourceVersion），供回执与审计对账。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class SnapshotEvidenceSearcher {
    /** DEFAULTTOPK */
    static final int DEFAULT_TOP_K = 4;
    /** MAXTOPK */
    static final int MAX_TOP_K = 8;

    /** Hit记录类 */
    public record Hit(Evidence evidence, int score) {}

    /**
     * 在快照证据集合内检索。
     *
     * @param snapshot 章快照（evidence 为冻结集合）
     * @param query    查询文本（任意长度；按词元命中计分）
     * @param topK     返回上限（null/非法 → 4；上限 8）
     */
    public List<Hit> search(BookCreationSnapshot snapshot, String query, Integer topK) {
        if (snapshot == null || snapshot.evidence() == null || snapshot.evidence().isEmpty()
                || query == null || query.isBlank()) {
            return List.of();
        }
        int limit = topK == null || topK <= 0 ? DEFAULT_TOP_K : Math.min(topK, MAX_TOP_K);
        List<String> terms = tokenize(query);
        if (terms.isEmpty()) {
            return List.of();
        }
        return snapshot.evidence().stream()
                .filter(Objects::nonNull)
                .filter(e -> e.text() != null && !e.text().isBlank())
                .map(evidence -> new Hit(evidence, score(evidence, terms)))
                .filter(hit -> hit.score() > 0)
                .sorted(Comparator.comparingInt(Hit::score).reversed()
                        .thenComparing(h -> h.evidence().id()))
                .limit(limit)
                .toList();
    }

    /** 计分：每个词元命中 +1；kind 权重（WIKI/SETTING=2，DRAFT/REFERENCE=1），重复上限防单条刷分 */
    private static int score(Evidence evidence, List<String> terms) {
        String text = evidence.text().toLowerCase(Locale.ROOT);
        String versionedText = (evidence.sourceVersion() == null ? "" : evidence.sourceVersion().toLowerCase(Locale.ROOT));
        int hits = 0;
        for (String term : terms) {
            if (text.contains(term)) {
                hits++;
            } else if (versionedText.contains(term) && !evidence.text().isBlank()) {
                hits += 1;
            }
        }
        if (hits == 0) {
            return 0;
        }
        int weight = switch (evidence.kind() == null ? "" : evidence.kind()) {
            case "WIKI", "SETTING" -> 2;
            default -> 1;
        };
        return Math.min(hits, terms.size()) * weight;
    }

    /** 词元化：中文按 2-gram，拉丁词按整词（与切块检索一致的粗口径，无需模型） */
    static List<String> tokenize(String query) {
        String normalized = query.toLowerCase(Locale.ROOT).strip();
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder latin = new StringBuilder();
        Runnable flushLatin = () -> {
            if (latin.length() > 0) {
                if (latin.length() >= 2) {
                    tokens.add(latin.toString());
                }
                latin.setLength(0);
            }
        };
        for (int i = 0; i < normalized.length(); i++) {
            char current = normalized.charAt(i);
            if (isCjk(current)) {
                flushLatin.run();
                if (i + 1 < normalized.length() && isCjk(normalized.charAt(i + 1))) {
                    tokens.add(normalized.substring(i, i + 2));
                } else {
                    tokens.add(String.valueOf(current));
                }
            } else if (Character.isLetterOrDigit(current)) {
                latin.append(current);
            } else {
                flushLatin.run();
            }
        }
        flushLatin.run();
        return tokens;
    }

    /** 判断是否Cjk */
    private static boolean isCjk(char c) {
        return c >= 0x3400 && c <= 0x9fff;
    }
}
