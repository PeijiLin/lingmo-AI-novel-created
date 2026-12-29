package com.linpj.novel.create.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link MaxCountTokenBatchingStrategy} 单元测试：验证 DashScope 条数上限、token 预算切分与超长单文档兜底。
 */
class MaxCountTokenBatchingStrategyTest {

    @Test
    void splitsByMaxBatchSizeTenForDashScopeLimit() {
        MaxCountTokenBatchingStrategy strategy = new MaxCountTokenBatchingStrategy(10, 6000);
        List<Document> docs = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            docs.add(new Document("短文本-" + i));
        }

        List<List<Document>> batches = strategy.batch(docs);

        assertEquals(List.of(10, 10, 5), batches.stream().map(List::size).toList());
        assertEquals(docs, batches.stream().flatMap(List::stream).toList());
    }

    @Test
    void splitsByTokenBudgetBeforeCountLimitAndHandlesOversizedSingleDocument() {
        MaxCountTokenBatchingStrategy strategy = new MaxCountTokenBatchingStrategy(10, 6000);
        Document doc1 = new Document("甲".repeat(3500));
        Document doc2 = new Document("乙".repeat(3000));
        Document oversized = new Document("丙".repeat(8000));
        Document doc4 = new Document("丁".repeat(2500));
        Document doc5 = new Document("戊".repeat(3500));

        List<List<Document>> batches = strategy.batch(List.of(doc1, doc2, oversized, doc4, doc5));

        assertEquals(4, batches.size());
        assertEquals(List.of(doc1), batches.get(0), "doc1+doc2=6500 超出 6000 预算，须先按预算切批");
        assertEquals(List.of(doc2), batches.get(1), "遇到超长单文档前须先冲刷当前未满批次");
        assertEquals(List.of(oversized), batches.get(2), "8000 字符超长单文档须独立成 1 元素批次且不丢失");
        assertEquals(List.of(doc4, doc5), batches.get(3), "2500+3500=6000 恰好命中预算上限，应留在同一批次");
    }

    @Test
    void emptyOrNullReturnsEmptyAndRejectsNonPositiveLimits() {
        MaxCountTokenBatchingStrategy strategy = new MaxCountTokenBatchingStrategy(10, 6000);
        assertTrue(strategy.batch(null).isEmpty());
        assertTrue(strategy.batch(List.of()).isEmpty());

        assertThrows(IllegalArgumentException.class, () -> new MaxCountTokenBatchingStrategy(0, 6000));
        assertThrows(IllegalArgumentException.class, () -> new MaxCountTokenBatchingStrategy(-1, 6000));
        assertThrows(IllegalArgumentException.class, () -> new MaxCountTokenBatchingStrategy(10, 0));
        assertThrows(IllegalArgumentException.class, () -> new MaxCountTokenBatchingStrategy(10, -50));
    }
}
