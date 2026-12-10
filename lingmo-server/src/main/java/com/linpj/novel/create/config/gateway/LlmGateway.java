package com.linpj.novel.create.config.gateway;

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

    ChatModel chatModel(ModelTask task);

    EmbeddingModel embeddingModel();
}
