package com.linpj.novel.create.config.gateway;

import com.linpj.novel.create.config.BookChatModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 默认网关实现：PIPELINE → 主 ChatModel bean；BOOK_LEDGER → BookChatModel 的模型
 * （其构造语义——JDK HttpClient、120s 读超时、重试模板 maxAttempts=1、保留上游
 * 状态/响应头——由整书账本层所有，与改造前经 bean 直连逐字节一致）。
 *
 * <p>embeddingModel 可缺位（starter 自动装配缺失时）：网关本身照常装配，
 * 仅 embeddingModel() 调用时快速失败，避免知识库以外的启动路径被牵连。
 */
@Component
public class DefaultLlmGateway implements LlmGateway {

    private final ChatModel mainModel;
    private final BookChatModel bookModel;
    private final EmbeddingModel embeddingModel;

    // @Qualifier 显式锁定手动装配的 chatModel bean（VectorStoreConfig）：
     // 自动配置另有 openAiChatModel，靠参数名兜底在改名后即歧义失败（真实启动实证）
    public DefaultLlmGateway(@Qualifier("chatModel") ChatModel mainModel, BookChatModel bookModel,
                             ObjectProvider<EmbeddingModel> embeddingModel) {
        this.mainModel = mainModel;
        this.bookModel = bookModel;
        this.embeddingModel = embeddingModel == null ? null : embeddingModel.getIfAvailable();
    }

    @Override
    public ChatModel chatModel(ModelTask task) {
        if (task == null) {
            throw new IllegalArgumentException("ModelTask 不能为空：调用方必须显式声明任务类型");
        }
        return switch (task) {
            case PIPELINE -> mainModel;
            case BOOK_LEDGER -> {
                if (bookModel == null || bookModel.model() == null) {
                    throw new IllegalStateException("BOOK_LEDGER 模型通道未装配（BookChatModel 缺位）");
                }
                yield bookModel.model();
            }
        };
    }

    @Override
    public EmbeddingModel embeddingModel() {
        if (embeddingModel == null) {
            throw new IllegalStateException("EmbeddingModel 未装配（spring.ai.openai.embedding 配置缺失或 starter 未启用）");
        }
        return embeddingModel;
    }
}
