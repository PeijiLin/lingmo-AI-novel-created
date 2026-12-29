package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterFinalizedMessage;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ChapterFinalizeService;
import com.linpj.novel.create.module.worldstate.service.WikiCuratorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.support.Acknowledgment;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S4：定稿消费者只在真正处理成功时回灌 RAG 与策展 Wiki */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChapterFinalizedConsumerTest {

    @Mock private ChapterFinalizeService finalizeService;
    @Mock private EmbeddingIndexService embeddingIndexService;
    @Mock private CreateBookService createBookService;
    @Mock private WikiCuratorService wikiCuratorService;
    @Mock private Acknowledgment ack;

    private ChapterFinalizedConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new ChapterFinalizedConsumer(finalizeService, embeddingIndexService,
                createBookService, wikiCuratorService);
        CreateBook draft = new CreateBook();
        draft.setId(41L);
        draft.setNumber(3);
        when(createBookService.getById(41L)).thenReturn(draft);
        when(embeddingIndexService.indexChapter(any(), anyInt(), any())).thenReturn(2);
    }

    private String message() {
        ChapterFinalizedMessage event = new ChapterFinalizedMessage();
        event.setBookId(14L);
        event.setChapterId(41L);
        event.setTitle("雪夜铸钟");
        event.setContent("沈砚推开铸钟坊的门，炉火未熄。");
        return JsonUtil.toJson(event);
    }

    @Test
    void 处理成功才回灌RAG并策展() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any())).thenReturn(true);

        consumer.onChapterFinalized(List.of(message()), ack);

        verify(embeddingIndexService).indexChapter(14L, 3, "沈砚推开铸钟坊的门，炉火未熄。");
        verify(wikiCuratorService).curate(14L, 41L, 3, "雪夜铸钟", "沈砚推开铸钟坊的门，炉火未熄。");
        verify(ack).acknowledge();
    }

    @Test
    void 重复定稿且chunk已存在时短路RAG与策展() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any())).thenReturn(false);
        when(embeddingIndexService.hasChapterChunks(14L, 3)).thenReturn(true);

        consumer.onChapterFinalized(List.of(message()), ack);

        verify(embeddingIndexService, never()).indexChapter(any(), anyInt(), any());
        verify(wikiCuratorService, never()).curate(any(), any(), any(), any(), any());
        verify(ack).acknowledge();
    }

    @Test
    void 重复定稿但chunk缺失时补回灌() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any())).thenReturn(false);
        when(embeddingIndexService.hasChapterChunks(14L, 3)).thenReturn(false);

        consumer.onChapterFinalized(List.of(message()), ack);

        // 上次投递在回灌前失败：hash 已标记 processed，本次靠缺失检查补回灌（策展仍跳过：无廉价缺失判据）
        verify(embeddingIndexService).indexChapter(14L, 3, "沈砚推开铸钟坊的门，炉火未熄。");
        verify(wikiCuratorService, never()).curate(any(), any(), any(), any(), any());
        verify(ack).acknowledge();
    }

    @Test
    void 策展异常整批nack重投而不是确认丢弃() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any())).thenReturn(true);
        doThrow(new RuntimeException("LLM 不可用")).when(wikiCuratorService)
                .curate(any(), any(), any(), any(), any());

        consumer.onChapterFinalized(List.of(message()), ack);

        verify(embeddingIndexService).indexChapter(any(), anyInt(), any());
        verify(ack, never()).acknowledge();
        verify(ack).nack(0, java.time.Duration.ofSeconds(15));
    }

    @Test
    void 定稿结算异常整批nack重投() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any()))
                .thenThrow(new IllegalStateException("结算失败"));

        consumer.onChapterFinalized(List.of(message()), ack);

        verify(ack, never()).acknowledge();
        verify(ack).nack(0, java.time.Duration.ofSeconds(15));
    }
}
