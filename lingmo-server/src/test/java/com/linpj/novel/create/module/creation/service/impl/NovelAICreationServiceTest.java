package com.linpj.novel.create.module.creation.service.impl;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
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
        service = new NovelAICreationService(chatClient, cards, mock(PgVectorStore.class),
                mock(CreateBookService.class), mock(BookInfoService.class));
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
        ReflectionTestUtils.setField(service, "embeddingApiKey", "sk-xxxx");

        String out = service.createContent(request(null)).blockFirst();

        assertEquals("generated text", out);
        assertEquals("book:11", conversationIdHolder.get());
        verify(spec, never()).advisors(any(org.springframework.ai.chat.client.advisor.api.Advisor.class));
    }

    @Test
    void withChapterIdAndEmbeddingKeepsRagAdvisor() {
        ReflectionTestUtils.setField(service, "embeddingApiKey", "sk-real-key-123");

        String out = service.createContent(request(424L)).blockFirst();

        assertEquals("generated text", out);
        assertNotNull(conversationIdHolder.get());
        verify(spec).advisors(any(org.springframework.ai.chat.client.advisor.api.Advisor.class));
    }
}
