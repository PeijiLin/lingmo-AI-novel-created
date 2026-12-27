package com.linpj.novel.create.module.creation.service.impl;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CreateBookService;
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

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

        CharacterCardsService cards = mock(CharacterCardsService.class);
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
}
