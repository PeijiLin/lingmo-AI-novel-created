package com.linpj.novel.create.consumer;

import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.pipeline.ChapterFinalizedMessage;
import com.linpj.novel.create.service.CreateBookService;
import com.linpj.novel.create.service.ingest.EmbeddingIndexService;
import com.linpj.novel.create.utils.JsonUtil;
import com.linpj.novel.create.worldstate.ChapterFinalizeService;
import com.linpj.novel.create.worldstate.WikiCuratorService;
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
    void 重复定稿短路RAG与策展() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any())).thenReturn(false);

        consumer.onChapterFinalized(List.of(message()), ack);

        verify(embeddingIndexService, never()).indexChapter(any(), anyInt(), any());
        verify(wikiCuratorService, never()).curate(any(), any(), any(), any(), any());
        verify(ack).acknowledge();
    }

    @Test
    void 策展异常不影响确认消息() {
        when(finalizeService.finalizeChapter(anyLong(), anyLong(), any(), any())).thenReturn(true);
        doThrow(new RuntimeException("LLM 不可用")).when(wikiCuratorService)
                .curate(any(), any(), any(), any(), any());

        consumer.onChapterFinalized(List.of(message()), ack);

        verify(embeddingIndexService).indexChapter(any(), anyInt(), any());
        verify(ack).acknowledge();
    }
}
