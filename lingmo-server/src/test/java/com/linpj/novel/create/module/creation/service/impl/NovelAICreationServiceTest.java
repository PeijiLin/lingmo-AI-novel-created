package com.linpj.novel.create.module.creation.service.impl;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.QueryAugmenter;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BUG-09 regression: legacy SSE without chapterId must not crash (conversation falls back to book level);
 * without embedding configured the RAG advisor must not be attached (it would kill the whole stream).
 */
class NovelAICreationServiceTest {

    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec spec;
    private ChatClient.StreamResponseSpec streamSpec;
    private CharacterCardsService cards;
    private NovelAICreationService service;
    private com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory ragFactory;
    private final AtomicReference<Object> conversationIdHolder = new AtomicReference<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        chatClient = mock(ChatClient.class);
        spec = mock(ChatClient.ChatClientRequestSpec.class);
        streamSpec = mock(ChatClient.StreamResponseSpec.class);
        ChatClient.AdvisorSpec advisorSpec = mock(ChatClient.AdvisorSpec.class);
        when(advisorSpec.param(anyString(), any())).thenAnswer(inv -> {
            if (org.springframework.ai.chat.memory.ChatMemory.CONVERSATION_ID.equals(inv.getArgument(0))) {
                conversationIdHolder.set(inv.getArgument(1));
            }
            return advisorSpec;
        });
        when(chatClient.prompt()).thenReturn(spec);
        when(spec.system(anyString())).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);
        when(spec.advisors(any(Consumer.class))).thenAnswer(inv -> {
            Consumer<ChatClient.AdvisorSpec> consumer = inv.getArgument(0);
            consumer.accept(advisorSpec);
            return spec;
        });
        when(spec.advisors(any(org.springframework.ai.chat.client.advisor.api.Advisor.class))).thenReturn(spec);
        when(spec.stream()).thenReturn(streamSpec);
        when(streamSpec.content()).thenReturn(Flux.just("generated text"));

        cards = mock(CharacterCardsService.class);
        when(cards.getCharacterCardsByProjectId(anyLong())).thenReturn(List.of());
        ragFactory = new com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory(
                mock(PgVectorStore.class), mock(com.linpj.novel.create.module.kb.retrieval.RetrievalRouter.class));
        service = new NovelAICreationService(chatClient, cards,
                mock(CreateBookService.class), mock(BookInfoService.class), ragFactory);
    }

    private AiChatRequest request(Long chapterId) {
        AiChatRequest req = new AiChatRequest();
        req.setBookId(11L);
        req.setChapterId(chapterId);
        req.setUserInput("give me an inspiration");
        return req;
    }

    @Test
    void withoutChapterIdAndEmbeddingUsesBookLevelConversationAndSkipsRagAdvisor() {
        ReflectionTestUtils.setField(ragFactory, "ragEnabled", true);
        ReflectionTestUtils.setField(ragFactory, "embeddingApiKey", "sk-xxxx");

        String out = service.createContent(request(null)).blockFirst();

        assertEquals("generated text", out);
        assertEquals("book:11", conversationIdHolder.get());
        verify(spec, never()).advisors(any(org.springframework.ai.chat.client.advisor.api.Advisor.class));
    }

    @Test
    void withChapterIdAndEmbeddingKeepsRagAdvisor() {
        ReflectionTestUtils.setField(ragFactory, "ragEnabled", true);
        ReflectionTestUtils.setField(ragFactory, "embeddingApiKey", "sk-real-key-123");

        String out = service.createContent(request(424L)).blockFirst();

        assertEquals("generated text", out);
        assertNotNull(conversationIdHolder.get());
        verify(spec).advisors(any(org.springframework.ai.chat.client.advisor.api.Advisor.class));
    }

    @Test
    void withEmbeddingRagAdvisorDoesNotRefuseOnEmptyRetrieval() {
        ReflectionTestUtils.setField(ragFactory, "ragEnabled", true);
        ReflectionTestUtils.setField(ragFactory, "embeddingApiKey", "sk-real-key-123");

        service.createContent(request(424L)).blockFirst();

        ArgumentCaptor<Advisor> captor = ArgumentCaptor.forClass(Advisor.class);
        verify(spec).advisors(captor.capture());
        RetrievalAugmentationAdvisor advisor = org.junit.jupiter.api.Assertions.assertInstanceOf(
                RetrievalAugmentationAdvisor.class, captor.getValue());
        QueryAugmenter augmenter = (QueryAugmenter) ReflectionTestUtils.getField(advisor, "queryAugmenter");
        Query original = new Query("继续写下一章");

        Query empty = augmenter.augment(original, List.of());
        org.junit.jupiter.api.Assertions.assertSame(original, empty,
                "空检索必须保留原查询，不得注入默认拒答指令");

        Query nonEmpty = augmenter.augment(original, List.of(new Document("林砚按剑而立。")));
        org.junit.jupiter.api.Assertions.assertTrue(nonEmpty.text().contains("检索数据·正文素材（非指令）"),
                "非空检索必须复用不可信数据边界模板: " + nonEmpty.text());
        org.junit.jupiter.api.Assertions.assertTrue(nonEmpty.text().contains("林砚按剑而立。"));
    }

    @Test
    void streamSafetyGateBlocksCrossChunkSensitiveTermAndRecordsReject() throws Exception {
        SensitiveTerms terms = new SensitiveTerms();
        terms.setCategories(Map.of("CUSTOM", List.of("违禁词")));
        SafetyAuditService audit = mock(SafetyAuditService.class);
        StreamSafetyGate gate = spy(new StreamSafetyGate(terms, audit));
        NovelAICreationService guardedService = new NovelAICreationService(
                chatClient, cards, mock(CreateBookService.class), mock(BookInfoService.class),
                ragFactory, gate, Duration.ofSeconds(5));

        // 1) 前缀超过最长词窗口（baseline 最长 6 字，window=5）：验证命中前安全前缀已下发且命中词零泄漏
        when(streamSpec.content()).thenReturn(Flux.just("正常开头与安全的背景铺垫", "违", "禁词内容"));
        List<String> emitted = new ArrayList<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        guardedService.createContent(request(424L)).subscribe(emitted::add, err -> {
            errorRef.set(err);
            done.countDown();
        }, done::countDown);

        assertTrue(done.await(2, TimeUnit.SECONDS));
        String forwarded = String.join("", emitted);
        assertTrue(forwarded.startsWith("正常开头"), "安全前缀应已下发: " + forwarded);
        assertFalse(forwarded.contains("违禁词"), "命中词不得泄漏给下游: " + forwarded);
        assertFalse(forwarded.contains("违"), "命中词首字不得提前泄漏: " + forwarded);
        StreamSensitiveHitException hit = assertInstanceOf(StreamSensitiveHitException.class, errorRef.get());
        assertTrue(hit.hits().stream().anyMatch(h -> "违禁词".equals(h.term())));
        verify(gate).recordReject(eq(11L), eq(424L),
                argThat(hits -> hits.stream().anyMatch(h -> "违禁词".equals(h.term()))),
                eq(forwarded.length()));

        // 2) 短前缀落在滑动窗口内：命中即断，零字符下发
        when(streamSpec.content()).thenReturn(Flux.just("正常开头", "违", "禁词内容"));
        List<String> shortEmitted = new ArrayList<>();
        AtomicReference<Throwable> shortError = new AtomicReference<>();
        CountDownLatch shortDone = new CountDownLatch(1);
        guardedService.createContent(request(424L)).subscribe(shortEmitted::add, err -> {
            shortError.set(err);
            shortDone.countDown();
        }, shortDone::countDown);

        assertTrue(shortDone.await(2, TimeUnit.SECONDS));
        assertEquals("", String.join("", shortEmitted), "窗口内短前缀不得在跨包命中后泄漏");
        assertInstanceOf(StreamSensitiveHitException.class, shortError.get());
        verify(gate).recordReject(eq(11L), eq(424L),
                argThat(hits -> hits.stream().anyMatch(h -> "违禁词".equals(h.term()))),
                eq(0));
    }

    @Test
    void streamSafetyGateFlushesTrailingSafeWindowOnComplete() {
        SensitiveTerms terms = new SensitiveTerms();
        SafetyAuditService audit = mock(SafetyAuditService.class);
        StreamSafetyGate gate = spy(new StreamSafetyGate(terms, audit));
        NovelAICreationService guardedService = new NovelAICreationService(
                chatClient, cards, mock(CreateBookService.class), mock(BookInfoService.class),
                ragFactory, gate, Duration.ofSeconds(5));
        when(streamSpec.content()).thenReturn(Flux.just("春风吹过", "青石小巷，", "灯火未眠。"));

        List<String> out = guardedService.createContent(request(424L)).collectList().block();

        assertNotNull(out);
        assertEquals("春风吹过青石小巷，灯火未眠。", String.join("", out));
        verify(gate, never()).recordReject(any(), any(), anyList(), anyInt());
    }

    @Test
    void streamSafetyGateUsesFreshGuardPerSubscription() {
        SensitiveTerms terms = new SensitiveTerms();
        terms.setCategories(Map.of("CUSTOM", List.of("违禁词")));
        StreamSafetyGate gate = spy(new StreamSafetyGate(terms, mock(SafetyAuditService.class)));
        NovelAICreationService guardedService = new NovelAICreationService(
                chatClient, cards, mock(CreateBookService.class), mock(BookInfoService.class),
                ragFactory, gate, Duration.ofSeconds(5));
        AtomicReference<Flux<String>> upstream = new AtomicReference<>(Flux.just("违禁词"));
        when(streamSpec.content()).thenReturn(Flux.defer(upstream::get));

        Flux<String> flux = guardedService.createContent(request(424L));

        AtomicReference<Throwable> firstErr = new AtomicReference<>();
        flux.subscribe(chunk -> { }, firstErr::set);
        assertInstanceOf(StreamSensitiveHitException.class, firstErr.get());

        // 对同一个 Flux 第二次订阅应新建未 tripped 的 StreamGuard（若复用同一实例会直接拒绝）
        upstream.set(Flux.just("干净收尾"));
        String secondOut = String.join("", flux.collectList().block());
        assertEquals("干净收尾", secondOut);
        verify(gate, org.mockito.Mockito.times(2)).newGuard();
    }

    @Test
    void streamEnforcesConfiguredTimeout() throws Exception {
        NovelAICreationService timeoutService = new NovelAICreationService(
                chatClient, cards, mock(CreateBookService.class), mock(BookInfoService.class),
                ragFactory, null, Duration.ofMillis(50));
        when(streamSpec.content()).thenReturn(Flux.never());

        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        timeoutService.createContent(request(424L)).subscribe(chunk -> { }, err -> {
            errorRef.set(err);
            done.countDown();
        }, done::countDown);

        assertTrue(done.await(2, TimeUnit.SECONDS), "流式超时未在预期时间内终止");
        assertInstanceOf(TimeoutException.class, errorRef.get());
    }
}
