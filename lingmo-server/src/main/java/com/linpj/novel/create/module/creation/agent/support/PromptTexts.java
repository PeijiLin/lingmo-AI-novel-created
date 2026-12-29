package com.linpj.novel.create.module.creation.agent.support;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Prompt 文本抽取工具：录制与回放共用同一逻辑，保证 (system, user) 与 L2 工具轨迹键在两端一致
 * ——回放确定性的前提（v2.0 设计 6.1）
 *
 * @author HL
 */
final class PromptTexts {

    /** 单字段截断上限：录制截断口径与回放键口径必须一致 */
    static final int MAX_FIELD_LENGTH = 64_000;

    private PromptTexts() {
    }

    /** 系统位文本（多段以空行连接；无则 null） */
    @Nullable
    static String systemOf(Prompt prompt) {
        return textOf(prompt, MessageType.SYSTEM);
    }

    /** 用户位文本（含记忆 advisor 注入的历史消息；无则 null） */
    @Nullable
    static String userOf(Prompt prompt) {
        return textOf(prompt, MessageType.USER);
    }

    /**
     * L2 工具调用轨迹摘要：仅当 Prompt 含 {@link MessageType#ASSISTANT} 或 {@link MessageType#TOOL}
     * 消息时返回有序摘要（保持 L1 录制精简且向后兼容）；无工具交互时返回 {@code null}。
     */
    @Nullable
    static List<Map<String, Object>> toolTrajectoryOf(Prompt prompt) {
        if (prompt == null || prompt.getInstructions() == null || prompt.getInstructions().isEmpty()) {
            return null;
        }
        List<Message> instructions = prompt.getInstructions();
        boolean hasToolInteraction = instructions.stream()
                .anyMatch(m -> m != null
                        && (m.getMessageType() == MessageType.ASSISTANT || m.getMessageType() == MessageType.TOOL));
        if (!hasToolInteraction) {
            return null;
        }
        List<Map<String, Object>> trajectory = new ArrayList<>();
        for (Message message : instructions) {
            if (message == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", message.getMessageType() == null ? null : message.getMessageType().name());
            item.put("text", truncate(message.getText()));
            if (message instanceof AssistantMessage assistant && assistant.hasToolCalls()) {
                List<Map<String, String>> calls = new ArrayList<>();
                for (AssistantMessage.ToolCall tc : assistant.getToolCalls()) {
                    Map<String, String> call = new LinkedHashMap<>();
                    call.put("id", tc.id());
                    call.put("type", tc.type());
                    call.put("name", tc.name());
                    call.put("arguments", truncate(tc.arguments()));
                    calls.add(call);
                }
                item.put("toolCalls", calls);
            }
            if (message instanceof ToolResponseMessage toolMessage
                    && toolMessage.getResponses() != null && !toolMessage.getResponses().isEmpty()) {
                List<Map<String, String>> responses = new ArrayList<>();
                for (ToolResponseMessage.ToolResponse tr : toolMessage.getResponses()) {
                    Map<String, String> response = new LinkedHashMap<>();
                    response.put("id", tr.id());
                    response.put("name", tr.name());
                    response.put("responseData", truncate(tr.responseData()));
                    responses.add(response);
                }
                item.put("responses", responses);
            }
            trajectory.add(item);
        }
        return trajectory;
    }

    /** 文本 */
    @Nullable
    private static String textOf(Prompt prompt, MessageType type) {
        if (prompt == null || prompt.getInstructions() == null || prompt.getInstructions().isEmpty()) {
            return null;
        }
        List<Message> instructions = prompt.getInstructions();
        String joined = instructions.stream()
                .filter(m -> m != null && m.getMessageType() == type && m.getText() != null)
                .map(Message::getText)
                .reduce((a, b) -> a + "\n\n" + b)
                .orElse(null);
        return truncate(joined);
    }

    /** 按统一上限截断文本字段 */
    @Nullable
    private static String truncate(@Nullable String value) {
        if (value != null && value.length() > MAX_FIELD_LENGTH) {
            return value.substring(0, MAX_FIELD_LENGTH) + "...(truncated)";
        }
        return value;
    }
}
