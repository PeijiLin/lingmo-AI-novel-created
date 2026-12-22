package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.agent.tool.AgentToolContext;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.Evidence;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/**
 * A3.3 evidence.search 工具测试：作用域拒绝、快照缺失语义、集合内检索与证据条目。
 */
class EvidenceSearchToolTest {

    private BookCreationContextService snapshots;
    private EvidenceSearchTool tool;

    @BeforeEach
    void setUp() {
        snapshots = mock(BookCreationContextService.class);
        tool = new EvidenceSearchTool(snapshots, new SnapshotEvidenceSearcher());
    }

    private AgentToolContext context(Map<String, Object> data) {
        return AgentToolContext.of(7L, "WRITING:1", data);
    }

    private BookCreationSnapshot snapshotWithEvidence() {
        var card = new ChapterCard(UUID.randomUUID(), "标题", "目标", "转折", 1000, "第1天");
        return new BookCreationSnapshot(1, 1, 8L, 21L, 2, UUID.randomUUID(), 1, 1, card,
                null, null, null, null, List.of(), "", List.of(), List.of(), List.of(), null,
                List.of(new Evidence("WIKI", 11, null, 5L, null, null, "v3", "温言是雾港的老邮差。")),
                false, null);
    }

    @Test
    void missingSnapshotScopeIsRejectedWithSemanticError() {
        var result = tool.execute(context(Map.of("role", "WRITER", "bookId", 8L)), "{\"query\":\"温言\"}");

        assertEquals("SNAPSHOT_CONTENT_MISSING：当前执行未绑定章快照，不能检索证据", result);
    }

    @Test
    void missingBindingYieldsMissingSnapshotNotException() {
        var result = tool.execute(context(Map.of(
                "role", "WRITER", "bookId", 8L, "snapshotId", 55L)), "{\"query\":\"温言\"}");

        assertTrue(String.valueOf(result).startsWith("SNAPSHOT_CONTENT_MISSING"));
    }

    @Test
    void emptyFrozenEvidenceIsOutOfScope() {
        var card = new ChapterCard(UUID.randomUUID(), "标题", "目标", "转折", 1000, "第1天");
        var empty = new BookCreationSnapshot(1, 1, 8L, 21L, 2, UUID.randomUUID(), 1, 1, card,
                null, null, null, null, List.of(), "", List.of(), List.of(), List.of(), null, List.of(), false, null);
        var key = UUID.randomUUID();
        when(snapshots.load(55L, "fp", 31L, key, 8L, 21L)).thenReturn(empty);

        var result = tool.execute(context(Map.of(
                "role", "WRITER", "bookId", 8L, "snapshotId", 55L, "bookRunId", 31L,
                "chapterKey", key.toString(), "fingerprint", "fp", "planId", 21L)), "{\"query\":\"温言\"}");

        assertTrue(String.valueOf(result).startsWith("EVIDENCE_OUT_OF_SCOPE"));
    }

    @Test
    void returnsEvidenceEntriesWithinSnapshot() {
        var key = UUID.randomUUID();
        when(snapshots.load(55L, "fp", 31L, key, 8L, 21L)).thenReturn(snapshotWithEvidence());

        var result = tool.execute(context(Map.of(
                "role", "CRITIC", "bookId", 8L, "snapshotId", 55L, "bookRunId", 31L,
                "chapterKey", key.toString(), "fingerprint", "fp", "planId", 21L)), "{\"query\":\"温言\",\"topK\":4}");

        var entries = assertInstanceOf(List.class, result);
        assertEquals(1, ((List<?>) entries).size());
        var entry = (Map<?, ?>) ((List<?>) entries).get(0);
        assertEquals("WIKI", entry.get("kind"));
        assertEquals(11L, ((Number) entry.get("id")).longValue());
        assertEquals("v3", entry.get("sourceVersion"));
        assertTrue(String.valueOf(entry.get("text")).contains("老邮差"));
    }

    @Test
    void missingSnapshotRowGivesMissingSemantics() {
        var key = UUID.randomUUID();
        when(snapshots.load(55L, "fp", 31L, key, 8L, 21L)).thenReturn(null);

        var result = tool.execute(context(Map.of(
                "role", "WRITER", "bookId", 8L, "snapshotId", 55L, "bookRunId", 31L,
                "chapterKey", key.toString(), "fingerprint", "fp", "planId", 21L)), "{\"query\":\"温言\"}");

        assertTrue(String.valueOf(result).startsWith("SNAPSHOT_CONTENT_MISSING"));
    }
}
