package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;

/**
 * LLM 网关（统一模型入口）：任务类型 → 模型通道的唯一路由点。
 *
 * <p>现状两条通道在收敛前散落在 VectorStoreConfig/BookChatModel 与各 Agent 的
 * 自建 ChatClient 中；本接口把「用哪个模型」收回网关，Agent 只声明任务类型。
 * 通道缺位时快速失败（明确任务名），而不是在调用深处 NPE。
 */
public interface LlmGateway {

    /** 对话模型 */
    ChatModel chatModel(ModelTask task);

    /**
     * 按运行时引用选模型：引用为 null/平台引用走 {@link #chatModel(ModelTask)} 原路径；
     * 用户自配引用由实现解析（构建并缓存）。默认实现保持旧行为，兼容既有桩与测试。
     */
    default ChatModel chatModel(ModelTask task, ModelRef ref) {
        return chatModel(task);
    }

    /** 嵌入向量模型 */
    EmbeddingModel embeddingModel();
}
