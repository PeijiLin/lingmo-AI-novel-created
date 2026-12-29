package com.linpj.novel.create.common.gateway;

import org.springframework.ai.chat.model.ChatModel;

/**
 * Critic 独立 60s 通道模型包装：避免在 Spring 上下文中新增第二个裸 {@link ChatModel} bean 引发按类型注入歧义。
 */
public record CriticChatModel(ChatModel model) {
}
