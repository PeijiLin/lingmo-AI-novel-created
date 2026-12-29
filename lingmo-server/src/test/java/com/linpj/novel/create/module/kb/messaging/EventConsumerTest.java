package com.linpj.novel.create.module.kb.messaging;

import com.linpj.novel.create.module.kb.pojo.KnowledgeBase;
import com.linpj.novel.create.module.kb.pojo.NovelKbSource;
import com.linpj.novel.create.module.kb.service.KnowledgeBaseService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.ingest.KbSourceService;
import com.linpj.novel.create.common.utils.FileUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.support.Acknowledgment;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 文档上传消费者确认语义：确定性坏消息停泊确认（ack），瞬时失败整批 nack 重投；
 * 入库中途失败必须把来源落 FAILED，不得永久停留在 PARSING。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EventConsumerTest {

    @Mock private FileUtil fileUtil;
    @Mock private KnowledgeBaseService knowledgeBaseService;
    @Mock private KbSourceService kbSourceService;
    @Mock private EmbeddingIndexService embeddingIndexService;
    @Mock private Acknowledgment ack;

    private EventConsumer consumer;
    private NovelKbSource source;

    private static final String EVENT = "{\"file\":\"http://minio/novel-files/test.txt\",\"knowledgeBaseId\":7}";

    @BeforeEach
    void setUp() {
        consumer = new EventConsumer(fileUtil, knowledgeBaseService, kbSourceService, embeddingIndexService);
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(7L);
        kb.setBookId(1L);
        kb.setUserId(2L);
        when(knowledgeBaseService.getById(7L)).thenReturn(kb);
        when(fileUtil.generateParams(anyString())).thenReturn(Map.of("objectName", "test.txt"));
        source = new NovelKbSource();
        source.setId(5L);
        when(kbSourceService.upsertUpload(any(), any(), anyString(), anyString())).thenReturn(source);
    }

    private InputStream textStream() {
        return new ByteArrayInputStream("hello world, this is a plain text document for tika".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void 缺字段的确定性坏消息停泊确认() {
        consumer.onEvent(List.of("{}"), ack);

        verify(ack).acknowledge();
        verify(ack, never()).nack(anyInt(), any(java.time.Duration.class));
    }

    @Test
    void 下载瞬时失败整批nack不确认() {
        when(fileUtil.downloadByUrlAsStream(anyString())).thenThrow(new RuntimeException("minio 不可用"));

        consumer.onEvent(List.of(EVENT), ack);

        verify(ack, never()).acknowledge();
        verify(ack).nack(0, java.time.Duration.ofSeconds(15));
    }

    @Test
    void 入库失败标FAILED并nack() {
        when(fileUtil.downloadByUrlAsStream(anyString())).thenAnswer(inv -> textStream());
        doThrow(new RuntimeException("embedding 通道超时"))
                .when(embeddingIndexService).indexSourceContent(any(), any(), anyString());

        consumer.onEvent(List.of(EVENT), ack);

        verify(kbSourceService).markFailed(source);
        verify(ack, never()).acknowledge();
        verify(ack).nack(0, java.time.Duration.ofSeconds(15));
    }

    @Test
    void 抽取文本超限停泊不入库() {
        String huge = "a".repeat(2_000_001);
        when(fileUtil.downloadByUrlAsStream(anyString()))
                .thenAnswer(inv -> new ByteArrayInputStream(huge.getBytes(StandardCharsets.UTF_8)));

        consumer.onEvent(List.of(EVENT), ack);

        // 确定性超限：停泊确认，不 nack 死循环；也不建源行
        verify(kbSourceService, never()).upsertUpload(any(), any(), anyString(), anyString());
        verify(ack).acknowledge();
        verify(ack, never()).nack(anyInt(), any(java.time.Duration.class));
    }

    @Test
    void 成功入库标记READY并确认() {
        when(fileUtil.downloadByUrlAsStream(anyString())).thenAnswer(inv -> textStream());
        when(embeddingIndexService.indexSourceContent(any(), any(), anyString())).thenReturn(3);

        consumer.onEvent(List.of(EVENT), ack);

        verify(kbSourceService).markReady(source, 3);
        verify(kbSourceService, never()).markFailed(any());
        verify(ack).acknowledge();
        verify(ack, never()).nack(anyInt(), any(java.time.Duration.class));
    }
}
