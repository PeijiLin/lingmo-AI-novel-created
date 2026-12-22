package com.linpj.novel.create.module.creation.messaging.consumer;

import com.linpj.novel.create.module.creation.agent.BookBibleAgent;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookBibleService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityWorker;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.director.BookDirectorWorker;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookReviewWorker;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeWorker;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.support.Acknowledgment;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 整书消费者路由冒烟：信封 eventType 匹配才委派核心、处理成功 ack、运行时失败 nack(15s)、
 * 坏 JSON/不匹配类型停泊 ack。此前这 6 个消费者的消息入口层零测试（核心逻辑已单测）。
 */
class WholeBookConsumersTest {

    private static String envelope(String eventType, String payloadJson) {
        return "{\"eventType\":\"" + eventType + "\",\"payload\":" + payloadJson + "}";
    }

    private static String taskEnvelope(String eventType, long taskId) {
        return envelope(eventType, "{\"taskId\":" + taskId + "}");
    }

    // ---------- 薄委派型四消费者共用断言 ----------

    @Test
    void continuityRoutesOnlyMatchingTypeAndNacksOnFailure() {
        var worker = mock(BookContinuityWorker.class);
        var consumer = new BookContinuityConsumer(worker);
        var ack = mock(Acknowledgment.class);

        consumer.onMessage(taskEnvelope("BOOK_EXTRACTION", 42L), ack);
        verify(worker).process(42L);
        verify(ack).acknowledge();

        consumer.onMessage(taskEnvelope("BOOK_DIRECTOR", 43L), ack);
        verify(worker, never()).process(43L);

        doThrow(new RuntimeException("boom")).when(worker).process(44L);
        consumer.onMessage(taskEnvelope("BOOK_EXTRACTION", 44L), ack);
        verify(ack).nack(Duration.ofSeconds(15));

        consumer.onMessage("不是JSON{{{", ack);
        verify(ack, org.mockito.Mockito.times(3)).acknowledge();
    }

    @Test
    void directorRoutesAndNacks() {
        var worker = mock(BookDirectorWorker.class);
        var consumer = new BookDirectorConsumer(worker);
        var ack = mock(Acknowledgment.class);

        consumer.onMessage(taskEnvelope("BOOK_DIRECTOR", 7L), ack);
        verify(worker).process(7L);
        verify(ack).acknowledge();

        consumer.onMessage(taskEnvelope("BOOK_REVIEW", 8L), ack);
        verify(worker, never()).process(8L);

        doThrow(new RuntimeException("boom")).when(worker).process(9L);
        consumer.onMessage(taskEnvelope("BOOK_DIRECTOR", 9L), ack);
        verify(ack).nack(Duration.ofSeconds(15));
    }

    @Test
    void reviewRoutesAndNacks() {
        var worker = mock(BookReviewWorker.class);
        var consumer = new BookReviewConsumer(worker);
        var ack = mock(Acknowledgment.class);

        consumer.onMessage(taskEnvelope("BOOK_REVIEW", 11L), ack);
        verify(worker).process(11L);
        verify(ack).acknowledge();

        consumer.onMessage("broken", ack);
        verify(ack, org.mockito.Mockito.times(2)).acknowledge();
        verify(worker, never()).process(12L);
    }

    @Test
    void volumeRoutesAndNacks() {
        var worker = mock(BookVolumeWorker.class);
        var consumer = new BookVolumeConsumer(worker);
        var ack = mock(Acknowledgment.class);

        consumer.onMessage(taskEnvelope("BOOK_VOLUME_PLANNING", 21L), ack);
        verify(worker).process(21L);
        verify(ack).acknowledge();

        doThrow(new RuntimeException("boom")).when(worker).process(22L);
        consumer.onMessage(taskEnvelope("BOOK_VOLUME_PLANNING", 22L), ack);
        verify(ack).nack(Duration.ofSeconds(15));
    }

    // ---------- 整书运行推进 ----------
    @Test
    void runConsumerAdvancesOnlyRunAdvanceEvents() {
        var advancer = mock(BookRunAdvancer.class);
        var consumer = new BookRunConsumer(advancer);
        var ack = mock(Acknowledgment.class);

        consumer.onMessage(envelope(BookRunWakeup.EVENT_TYPE, "{\"runId\":5,\"version\":2}"), ack);
        ArgumentCaptor<BookRunWakeup.Event> captor = ArgumentCaptor.forClass(BookRunWakeup.Event.class);
        verify(advancer).advance(captor.capture());
        assertEquals(5L, captor.getValue().runId());
        verify(ack).acknowledge();

        consumer.onMessage(taskEnvelope("BOOK_DIRECTOR", 3L), ack);
        verify(advancer, org.mockito.Mockito.times(1)).advance(any());

        doThrow(new RuntimeException("boom")).when(advancer).advance(any(BookRunWakeup.Event.class));
        consumer.onMessage(envelope(BookRunWakeup.EVENT_TYPE, "{\"runId\":6,\"version\":1}"), ack);
        verify(ack).nack(Duration.ofSeconds(15));
    }

    // ---------- 设定集消费者（路由与认领层） ----------
    @Test
    void bibleConsumerClaimsOnlyBibleEvents() {
        var executions = mock(BookCreationExecution.class);
        var consumer = new BookBibleConsumer(
                mock(BookBibleService.class), mock(BookBibleAgent.class), executions,
                mock(BookLeaseHeartbeat.class), mock(BookModelCalls.class));
        var ack = mock(Acknowledgment.class);

        // 匹配事件：进入认领（mock 未桩 claim 返回 null → 本条无事，照常 ack）
        consumer.onMessage(taskEnvelope("BOOK_BIBLE", 9L), ack);
        verify(executions).claim(9L, com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind.BOOK_BIBLE);
        verify(ack).acknowledge();

        consumer.onMessage(taskEnvelope("BOOK_RUN_ADVANCE", 10L), ack);
        verify(executions, org.mockito.Mockito.times(1))
                .claim(org.mockito.ArgumentMatchers.anyLong(), any());
        verify(ack, org.mockito.Mockito.times(2)).acknowledge();
    }

    @Test
    void bibleConsumerBadJsonParksWithoutClaim() {
        var executions = mock(BookCreationExecution.class);
        var consumer = new BookBibleConsumer(
                mock(BookBibleService.class), mock(BookBibleAgent.class), executions,
                mock(BookLeaseHeartbeat.class), mock(BookModelCalls.class));
        var ack = mock(Acknowledgment.class);

        consumer.onMessage("{{{", ack);

        // BookBibleConsumer 的解析失败走 nack 重投（与其它消费者的停泊 ack 不同，此处按现状锁定语义）
        verifyNoInteractions(executions);
        verify(ack).nack(Duration.ofSeconds(15));
    }
}
