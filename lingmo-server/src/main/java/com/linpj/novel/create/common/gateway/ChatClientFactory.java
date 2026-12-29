package com.linpj.novel.create.common.gateway;

import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.ModelCallRecorder;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatModel;

/**
 * ChatClient 装配单点：全仓唯一构建 {@link ChatClient} 的地方（工程化收敛 J-4）。
 *
 * <p>advisor 组合由调用方显式选择，不提供隐式默认——与既有各 Agent 的 advisor 矩阵一一对应：
 * <ul>
 *   <li>{@link #recorded}：Planner / Critic / Extraction / Book 系列 / Director / 三个 L2Gateway
 *       （挂 {@link ModelCallRecorder}，agentName 进录制条目）；</li>
 *   <li>{@link #withMemory}：Writer 旧拼接路径（assembler 关闭时）与 FAST 入口
 *       （只挂记忆 advisor，不挂 recorder；Writer 计量走流内 {@code BookModelUsage.Capture.beginStream()}）；</li>
 *   <li>{@link #plain}：Writer 候选通道、Polisher 等（无任何默认 advisor）。</li>
 * </ul>
 *
 * <p>本类只统一「装配样板」；「选哪个模型/客户端」的选择语义（平台/用户自配引用、
 * Extraction 会话路由、Critic 异源模型、candidate 通道切换）留在各 Agent。
 *
 * @author HL
 */
public final class ChatClientFactory {

    private ChatClientFactory() {
    }

    /** 裸客户端：无默认 advisor。 */
    public static ChatClient plain(ChatModel model) {
        return ChatClient.builder(model).build();
    }

    /** 仅挂调用录制 advisor（agentName 进录制条目）。 */
    public static ChatClient recorded(ChatModel model, String agentName, ModelCallLog modelCallLog) {
        return ChatClient.builder(model)
                .defaultAdvisors(new ModelCallRecorder(agentName, modelCallLog))
                .build();
    }

    /** 仅挂对话记忆 advisor（窗口截断由 ChatMemory 实现承担）。 */
    public static ChatClient withMemory(ChatModel model, ChatMemory chatMemory) {
        return ChatClient.builder(model)
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
                .build();
    }
}