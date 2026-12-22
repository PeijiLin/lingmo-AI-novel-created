package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.bookcreation.chapter.ChapterSettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ChapterSettlementConsumerTest {

    @Test
    void 结算消息派发到结算服务并确认() {
        var settlements = mock(ChapterSettlementService.class);
        var ack = mock(Acknowledgment.class);

        new ChapterSettlementConsumer(settlements).onMessage("""
                {"businessKey":"chapter-settlement:51:2","eventType":"BOOK_CHAPTER_SETTLEMENT",
                 "payload":{"settlementId":61,"bookId":8,"chapterId":51,"contentRevision":2,"ordinal":7}}
                """, ack);

        verify(settlements).process(61L);
        verify(ack).acknowledge();
    }

    @Test
    void 其他整书事件直接确认不派发() {
        var settlements = mock(ChapterSettlementService.class);
        var ack = mock(Acknowledgment.class);

        new ChapterSettlementConsumer(settlements).onMessage("""
                {"businessKey":"book-extraction:44","eventType":"BOOK_EXTRACTION","payload":{"taskId":44}}
                """, ack);

        verify(ack).acknowledge();
        verifyNoInteractions(settlements);
    }

    @Test
    void 结算失败时退避重投() {
        var settlements = mock(ChapterSettlementService.class);
        var ack = mock(Acknowledgment.class);
        doThrow(new IllegalStateException("数据库抖动")).when(settlements).process(61L);

        new ChapterSettlementConsumer(settlements).onMessage("""
                {"businessKey":"chapter-settlement:51:2","eventType":"BOOK_CHAPTER_SETTLEMENT",
                 "payload":{"settlementId":61,"bookId":8,"chapterId":51,"contentRevision":2,"ordinal":7}}
                """, ack);

        verify(ack).nack(any(Duration.class));
    }
}
