package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.worldstate.service.WikiCuratorService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class ChapterSettlementServiceTest {

    private final BookSettlementMapper storage = mock(BookSettlementMapper.class);
    private final ChapterSettlementCore core = mock(ChapterSettlementCore.class);
    private final EmbeddingIndexService embeddings = mock(EmbeddingIndexService.class);
    private final WikiCuratorService wiki = mock(WikiCuratorService.class);
    private final ChapterSettlementRebuildGate rebuildGate = mock(ChapterSettlementRebuildGate.class);
    private final ChapterSettlementService service =
            new ChapterSettlementService(storage, core, embeddings, wiki, rebuildGate);

    @Test
    void 核心完成后回灌RAG并策展Wiki() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);

        service.process(55);

        verify(embeddings).indexChapter(8L, 7, "雨夜，他推开了旧宅的门。");
        verify(storage).markRagDone(55);
        verify(wiki).curate(8L, 51L, 7, "雾港", "雨夜，他推开了旧宅的门。");
        verify(storage).markWikiDone(55);
        // L2：投影推进后交由重建门禁评估（清除标记 / 唤醒等待任务由 Gate 内部决定）
        verify(rebuildGate).onProjectionComplete(55);
    }

    @Test
    void 旧版本晚到发现更新版本则整行作废() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(true);

        service.process(55);

        verify(storage).supersedeStages(55);
        verifyNoInteractions(core, embeddings, wiki);
    }

    @Test
    void 前序章未完成时核心阻塞且不投影() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.BLOCKED);

        service.process(55);

        verifyNoInteractions(embeddings, wiki);
        verify(storage, never()).markRagDone(anyLong());
        verify(storage, never()).markWikiDone(anyLong());
    }

    @Test
    void 核心终态失败时不投影() {
        when(storage.find(55L)).thenReturn(settlement("FAILED", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.FAILED);

        service.process(55);

        verifyNoInteractions(embeddings, wiki);
    }

    @Test
    void RAG失败不拖累Wiki并登记退避() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);
        doThrow(new IllegalStateException("embedding 通道异常")).when(embeddings).indexChapter(8L, 7, "雨夜，他推开了旧宅的门。");

        service.process(55);

        verify(storage).markRagFailed(eq(55L), any(Instant.class));
        verify(wiki).curate(anyLong(), anyLong(), anyInt(), anyString(), anyString());
        verify(storage).markWikiDone(55);
    }

    @Test
    void RAG鉴权失败登记书级警告且仍退避() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);
        doThrow(new IllegalStateException("401 Unauthorized: Incorrect API key provided"))
                .when(embeddings).indexChapter(8L, 7, "雨夜，他推开了旧宅的门。");

        service.process(55);

        verify(storage).markRagFailed(eq(55L), any(Instant.class));
        verify(storage).markRagWarning(eq(8L), eq("EMBEDDING_AUTH"), anyString(), any(Instant.class));
    }

    @Test
    void RAG非鉴权失败不登记书级警告() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);
        doThrow(new IllegalStateException("embedding 通道暂时不可用"))
                .when(embeddings).indexChapter(8L, 7, "雨夜，他推开了旧宅的门。");

        service.process(55);

        verify(storage, never()).markRagWarning(anyLong(), anyString(), anyString(), any(Instant.class));
        verify(storage, never()).clearRagWarning(anyLong());
    }

    @Test
    void RAG回灌成功清除书级警告() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);

        service.process(55);

        verify(storage).markRagDone(55);
        verify(storage).clearRagWarning(8L);
    }

    @Test
    void Wiki失败同样退避且不回滚RAG() {
        when(storage.find(55L)).thenReturn(settlement("DONE", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.ALREADY_DONE);
        doThrow(new IllegalStateException("wiki 模型异常")).when(wiki)
                .curate(anyLong(), anyLong(), anyInt(), anyString(), anyString());

        service.process(55);

        verify(storage).markRagDone(55);
        verify(storage).markWikiFailed(eq(55L), any(Instant.class));
    }

    @Test
    void RAG超过最大尝试次数后停止自动重试() {
        when(storage.find(55L)).thenReturn(settlement("DONE", "FAILED", ChapterSettlementService.MAX_PROJECTION_ATTEMPTS, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.ALREADY_DONE);

        service.process(55);

        verifyNoInteractions(embeddings);
        verify(wiki).curate(anyLong(), anyLong(), anyInt(), anyString(), anyString());
        verify(storage).markWikiDone(55);
    }

    @Test
    void 全部完成的重复消息直接跳过() {
        when(storage.find(55L)).thenReturn(settlement("DONE", "DONE", 9, "DONE", 9));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.ALREADY_DONE);

        service.process(55);

        verifyNoInteractions(embeddings, wiki);
        verify(storage, never()).markRagDone(anyLong());
        verify(storage, never()).markWikiDone(anyLong());
    }

    @Test
    void 记录不存在按缺位返回() {
        when(storage.find(55L)).thenReturn(null);
        service.process(55);
        verifyNoInteractions(core, embeddings, wiki);
    }

    @Test
    void 核心完成后级联推进后继章() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);
        // 本章 DONE 后立即推进同书下一章，无需等 10s 补偿扫描
        when(storage.pendingSuccessors(8L, 7, 1)).thenReturn(java.util.List.of(66L));
        var next = new BookSettlementMapper.Settlement(66L, 8L, 52L, 2L, 8, "归途", "PENDING", null,
                "PENDING", 0, null, "PENDING", 0, null, document(), EXTRACTION);
        when(storage.find(66L)).thenReturn(next);
        when(storage.hasNewerRevision(52L, 2L)).thenReturn(false);
        when(core.settle(66L)).thenReturn(ChapterSettlementCore.Outcome.DONE);

        service.process(55);

        verify(core).settle(66L);
        verify(storage).markRagDone(66L);
    }

    @Test
    void 后继章阻塞时级联停止不继续后续() {
        when(storage.find(55L)).thenReturn(settlement("PENDING", "PENDING", 0, "PENDING", 0));
        when(storage.hasNewerRevision(51L, 2L)).thenReturn(false);
        when(core.settle(55L)).thenReturn(ChapterSettlementCore.Outcome.DONE);
        when(storage.pendingSuccessors(8L, 7, 1)).thenReturn(java.util.List.of(66L));
        var next = new BookSettlementMapper.Settlement(66L, 8L, 52L, 2L, 8, "归途", "PENDING", null,
                "PENDING", 0, null, "PENDING", 0, null, document(), EXTRACTION);
        when(storage.find(66L)).thenReturn(next);
        when(storage.hasNewerRevision(52L, 2L)).thenReturn(false);
        when(core.settle(66L)).thenReturn(ChapterSettlementCore.Outcome.BLOCKED);

        service.process(55);

        verify(core).settle(66L);
        verify(storage, never()).pendingSuccessors(8L, 8, 1);
    }

    @Test
    void 退避按指数增长且封顶三十分钟() {
        assertEquals(Duration.ofMinutes(1),
                Duration.between(Instant.now(), ChapterSettlementService.backoff(1)).truncatedTo(ChronoUnit.MINUTES));
        assertEquals(Duration.ofMinutes(8),
                Duration.between(Instant.now(), ChapterSettlementService.backoff(4)).truncatedTo(ChronoUnit.MINUTES));
        assertEquals(Duration.ofMinutes(30),
                Duration.between(Instant.now(), ChapterSettlementService.backoff(20)).truncatedTo(ChronoUnit.MINUTES));
    }

    private BookSettlementMapper.Settlement settlement(String coreStatus, String ragStatus, int ragAttempts,
                                                       String wikiStatus, int wikiAttempts) {
        return new BookSettlementMapper.Settlement(55L, 8L, 51L, 2L, 7, "雾港", coreStatus, null,
                ragStatus, ragAttempts, null, wikiStatus, wikiAttempts, null, document(), EXTRACTION);
    }

    private static final String EXTRACTION = """
            {"schemaVersion":1,"storyTime":"第三天夜里","summary":"温言在渡口与旧友重逢。","facts":[]}
            """;

    private String document() {
        return """
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"雨夜，他推开了旧宅的门。"}]}]}
                """;
    }
}
