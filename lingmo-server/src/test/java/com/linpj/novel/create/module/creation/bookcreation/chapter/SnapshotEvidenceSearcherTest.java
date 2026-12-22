package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.Evidence;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/**
 * A3.3 快照证据检索测试：集合内确定性检索、topK 边界、权重排序、空输入。
 */
class SnapshotEvidenceSearcherTest {

    private final SnapshotEvidenceSearcher searcher = new SnapshotEvidenceSearcher();

    private Evidence evidence(String kind, long id, String text) {
        return new Evidence(kind, id, null, null, null, null, "v1", text);
    }

    private BookCreationSnapshot snapshot(List<Evidence> evidence) {
        var card = new ChapterCard(UUID.randomUUID(), "标题", "目标", "转折", 1000, "第1天");
        return new BookCreationSnapshot(1, 1, 1, 1, 1, UUID.randomUUID(), 1, 1, card,
                null, null, null, null, List.of(), "", List.of(), List.of(), List.of(), null,
                evidence, false, null);
    }

    @Test
    void matchesByKeywordWithinSnapshotOnly() {
        var snapshot = snapshot(List.of(
                evidence("WIKI", 1, "温言是雾港的老邮差，保管着一封未投递的信。"),
                evidence("DRAFT", 2, "沈青梧在城南槐花巷改了姓氏。"),
                evidence("REFERENCE", 3, "渡口的航运记录停留在二十年前。")));

        var hits = searcher.search(snapshot, "温言的邮差身份", null);

        assertTrue(hits.stream().allMatch(h -> h.evidence().id() == 1), "只有命中的证据返回");
        assertEquals(1, hits.size());
    }

    @Test
    void wikiEvidenceOutranksDraftOnTie() {
        var snapshot = snapshot(List.of(
                evidence("DRAFT", 2, "温言与沈青梧在槐花巷见面。"),
                evidence("WIKI", 1, "温言与沈青梧的旧识关系。")));

        var hits = searcher.search(snapshot, "温言", null);

        assertEquals(2, hits.size());
        assertEquals(1, hits.get(0).evidence().id(), "WIKI 权重高于 DRAFT");
        assertTrue(hits.get(0).score() >= hits.get(1).score());
    }

    @Test
    void topKDefaultsToFourAndCapsAtEight() {
        var many = new java.util.ArrayList<Evidence>();
        for (long i = 1; i <= 20; i++) {
            many.add(evidence("WIKI", i, "第" + i + "条雾港渡口证据"));
        }
        var snapshot = snapshot(many);

        assertEquals(4, searcher.search(snapshot, "雾港渡口", null).size(), "默认 topK=4");
        assertEquals(8, searcher.search(snapshot, "雾港渡口", 99).size(), "上限 8");
        assertEquals(2, searcher.search(snapshot, "雾港渡口", 2).size());
    }

    @Test
    void unknownQueryReturnsEmpty() {
        var snapshot = snapshot(List.of(evidence("WIKI", 1, "温言是老邮差。")));

        assertTrue(searcher.search(snapshot, "完全无关的检索词", null).isEmpty());
    }

    @Test
    void blankOrMissingInputsAreSafe() {
        var snapshot = snapshot(List.of(evidence("WIKI", 1, "温言是老邮差。")));

        assertTrue(searcher.search(snapshot, "", null).isEmpty());
        assertTrue(searcher.search(null, "温言", null).isEmpty());
        assertTrue(searcher.search(snapshot(List.of()), "温言", null).isEmpty());
    }

    @Test
    void chineseBigramAndLatinTokensBothMatch() {
        var snapshot = snapshot(List.of(
                evidence("WIKI", 1, "Arctic lighthouse keepers journal（北极灯塔日志）")));

        assertTrue(searcher.search(snapshot, "lighthouse", null).size() == 1);
        assertTrue(searcher.search(snapshot, "北极", null).size() == 1);
    }
}
