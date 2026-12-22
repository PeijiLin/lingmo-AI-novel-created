package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.config.BookChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 任务型模型网关路由：PIPELINE 走主模型（现状 chatModel bean），BOOK_LEDGER 走
 * 整书账本模型（BookChatModel，自带重试=1 与 JDK HttpClient 语义），embedding 独立通道。
 * 路由只是把既有两条通道显式收敛为一处，行为必须与改造前逐字节可比。
 */
class LlmGatewayTest {

    private final ChatModel mainModel = mock(ChatModel.class);
    private final ChatModel bookModel = mock(ChatModel.class);
    private final EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
    private final LlmGateway gateway = new DefaultLlmGateway(
            mainModel, new BookChatModel(bookModel), providerOf(embeddingModel));

    @SuppressWarnings("unchecked")
    private static ObjectProvider<EmbeddingModel> providerOf(EmbeddingModel model) {
        ObjectProvider<EmbeddingModel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(model);
        return provider;
    }

    @Test
    void pipelineTaskRoutesToMainModel() {
        assertSame(mainModel, gateway.chatModel(ModelTask.PIPELINE));
    }

    @Test
    void bookLedgerTaskRoutesToBookModel() {
        assertSame(bookModel, gateway.chatModel(ModelTask.BOOK_LEDGER));
    }

    @Test
    void embeddingModelExposedIndependently() {
        assertSame(embeddingModel, gateway.embeddingModel());
    }

    @Test
    void missingBookModelFailsFastOnBookLedgerTask() {
        LlmGateway withoutBook = new DefaultLlmGateway(mainModel, null, providerOf(embeddingModel));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> withoutBook.chatModel(ModelTask.BOOK_LEDGER));
        assertEquals(true, e.getMessage().contains("BOOK_LEDGER"));
    }

    @Test
    void missingEmbeddingFailsFastWithClearMessage() {
        LlmGateway withoutEmbedding = new DefaultLlmGateway(mainModel, new BookChatModel(bookModel), null);
        assertThrows(IllegalStateException.class, withoutEmbedding::embeddingModel);
    }

    @Test
    void nullTaskRejected() {
        assertThrows(IllegalArgumentException.class, () -> gateway.chatModel(null));
    }
}
