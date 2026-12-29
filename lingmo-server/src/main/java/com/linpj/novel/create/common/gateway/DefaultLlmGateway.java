package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.config.BookChatModel;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 默认网关实现：PIPELINE → 主 ChatModel bean；BOOK_LEDGER → BookChatModel 的模型
 * （其构造语义——共享 JDK HttpClient、120s 读超时、重试模板 maxAttempts=1、保留上游
 * 状态/响应头——由整书账本层所有）；CRITIC → CriticChatModel 独立 60s 通道
 * （缺位时优雅回落主模型）。
 *
 * <p>embeddingModel 可缺位（starter 自动装配缺失时）：网关本身照常装配，
 * 仅 embeddingModel() 调用时快速失败，避免知识库以外的启动路径被牵连。
 */
@Component
public class DefaultLlmGateway implements LlmGateway {

    /** 主模型 */
    private final ChatModel mainModel;
    /** 书籍模型 */
    private final BookChatModel bookModel;
    /** Critic 独立 60s 模型（可选，缺位时回落 mainModel） */
    private final CriticChatModel criticModel;
    /** 嵌入向量模型 */
    private final EmbeddingModel embeddingModel;
    /** 用户模型解析器 */
    private final UserModelResolver userModelResolver;

    @Autowired
    // @Qualifier 显式锁定 Spring AI 自动配置的主模型 bean（openAiChatModel）：
    // 属性走 spring.ai.openai.chat.*（chat 级覆盖 base 级，已按 1.1.2 源码核实），
    // 不再手工声明双轨 bean；BY TYPE 注入存在多候选风险，故显式限定。
    public DefaultLlmGateway(@Qualifier("openAiChatModel") ChatModel mainModel, BookChatModel bookModel,
                             ObjectProvider<EmbeddingModel> embeddingModel,
                             ObjectProvider<UserModelResolver> userModelResolver,
                             ObjectProvider<CriticChatModel> criticModel) {
        this.mainModel = mainModel;
        this.bookModel = bookModel;
        this.criticModel = criticModel == null ? null : criticModel.getIfAvailable();
        this.embeddingModel = embeddingModel == null ? null : embeddingModel.getIfAvailable();
        this.userModelResolver = userModelResolver == null ? null : userModelResolver.getIfAvailable();
    }

    /** 兼容构造（单测与历史装配）：无独立 CriticChatModel 时 CRITIC 回落主模型。 */
    public DefaultLlmGateway(@Qualifier("openAiChatModel") ChatModel mainModel, BookChatModel bookModel,
                             ObjectProvider<EmbeddingModel> embeddingModel,
                             ObjectProvider<UserModelResolver> userModelResolver) {
        this(mainModel, bookModel, embeddingModel, userModelResolver, null);
    }

    /** 兼容构造（单测与历史装配）：无用户模型解析器时用户引用一律回落平台模型。 */
    public DefaultLlmGateway(@Qualifier("openAiChatModel") ChatModel mainModel, BookChatModel bookModel,
                             ObjectProvider<EmbeddingModel> embeddingModel) {
        this(mainModel, bookModel, embeddingModel, null, null);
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
            case CRITIC -> criticModel != null && criticModel.model() != null ? criticModel.model() : mainModel;
        };
    }

    @Override
    public ChatModel chatModel(ModelTask task, ModelRef ref) {
        if (ref == null || ref.isPlatform() || userModelResolver == null) {
            return chatModel(task);
        }
        ChatModel userModel = userModelResolver.resolve(task, ref);
        return userModel != null ? userModel : chatModel(task);
    }

    @Override
    public EmbeddingModel embeddingModel() {
        if (embeddingModel == null) {
            throw new IllegalStateException("EmbeddingModel 未装配（spring.ai.openai.embedding 配置缺失或 starter 未启用）");
        }
        return embeddingModel;
    }
}
