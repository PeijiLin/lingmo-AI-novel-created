package com.linpj.novel.create.module.creation.agent.support;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * 模型回放器：从 JSONL 录制建索引，按 (system, user[, messages]) 内容哈希回放固定响应
 * （v2.0 设计 6.1：录制回放一等测试能力——隔离模型随机性，实验可复现）
 *
 * - L1 键 = sha256(system + '\\u241F' + user)；L2 含工具轨迹时追加 '\\u241F' + canonical(messages)
 * - 同键多条录制只取首条（确定性要求；多温度/多次采样需在录制侧隔离为不同文件）
 * - error / 无响应且无工具调用条目跳过（失败样本进 S1 探针统计，不参与回放）
 *
 * @author HL
 */
public final class ModelReplay {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(ModelReplay.class);
    /** 规范化 JSON 序列化器（与 ModelCallLog 一致保留 null，确保 L2 轨迹键两端同源） */
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();

    /** 对外暴露的可回放条目（不含 system/user 全文，避免污染消费端内存） */
    public record RecordedCall(String agent, String response, long tokens, String model,
                               List<AssistantMessage.ToolCall> toolCalls) {
        /** 兼容 4 参数构造（纯文本录制条目） */
        public RecordedCall(String agent, String response, long tokens, String model) {
            this(agent, response, tokens, model, List.of());
        }

        public RecordedCall {
            toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        }
    }

    /** 索引内部条目（携带键计算所需的 system/user 与可选 L2 轨迹） */
    private record Entry(String system, String user, String trajectoryKey, String agent,
                         String response, long tokens, String model,
                         List<AssistantMessage.ToolCall> toolCalls) {
    }

    /** 索引映射 */
    private final Map<String, Entry> index;

    private ModelReplay(Map<String, Entry> index) {
        this.index = index;
    }

    /**
     * 加载 JSONL 录制文件（文件缺失返回空回放器并告警，便于测试占位）
     */
    public static ModelReplay load(Path jsonl) {
        Map<String, Entry> index = new HashMap<>();
        if (jsonl == null || !Files.exists(jsonl)) {
            log.warn("回放文件不存在: {}", jsonl);
            return new ModelReplay(index);
        }
        int skipped = 0;
        try {
            List<String> lines = Files.readAllLines(jsonl, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                Entry entry = parse(line);
                if (entry == null) {
                    skipped++;
                    continue;
                }
                index.putIfAbsent(keyOf(entry.system(), entry.user(), entry.trajectoryKey()), entry);
            }
        } catch (IOException e) {
            throw new IllegalStateException("回放文件读取失败: " + jsonl, e);
        }
        log.info("回放索引加载完成: size={}, skipped={}", index.size(), skipped);
        return new ModelReplay(index);
    }

    /**
     * 解析单行：失败调用（带 error，或既无响应文本又无 toolCalls）与坏行返回 null，不参与回放
     */
    private static Entry parse(String line) {
        try {
            JsonObject entry = JsonParser.parseString(line).getAsJsonObject();
            if (entry.get("error") != null && !entry.get("error").isJsonNull()) {
                return null;
            }
            String response = text(entry, "response");
            List<AssistantMessage.ToolCall> toolCalls = parseToolCalls(entry);
            if (response == null && toolCalls.isEmpty()) {
                return null;
            }
            long tokens = entry.get("tokens") == null || entry.get("tokens").isJsonNull()
                    ? 0L : entry.get("tokens").getAsLong();
            return new Entry(
                    text(entry, "system"),
                    text(entry, "user"),
                    parseTrajectoryKey(entry),
                    text(entry, "agent"),
                    response,
                    tokens,
                    text(entry, "model"),
                    toolCalls);
        } catch (Exception e) {
            return null; // 坏行跳过：单行脏数据不毁掉整个回放
        }
    }

    /** 解析可选的 L2 toolCalls 数组 */
    private static List<AssistantMessage.ToolCall> parseToolCalls(JsonObject entry) {
        JsonElement rawCalls = entry.get("toolCalls");
        if (rawCalls == null || !rawCalls.isJsonArray()) {
            return List.of();
        }
        List<AssistantMessage.ToolCall> calls = new ArrayList<>();
        for (JsonElement element : rawCalls.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject obj = element.getAsJsonObject();
            calls.add(new AssistantMessage.ToolCall(
                    text(obj, "id"),
                    text(obj, "type"),
                    text(obj, "name"),
                    text(obj, "arguments")));
        }
        return calls;
    }

    /** 解析可选的 L2 messages 轨迹并做规范化序列化 */
    private static String parseTrajectoryKey(JsonObject entry) {
        JsonElement messages = entry.get("messages");
        if (messages == null || messages.isJsonNull()) {
            return null;
        }
        if (messages.isJsonArray() && messages.getAsJsonArray().isEmpty()) {
            return null;
        }
        return GSON.toJson(messages);
    }

    /** 将 PromptTexts 输出的轨迹列表序列化为与 JSONL 解析一致的键片段 */
    private static String trajectoryKeyOf(List<Map<String, Object>> trajectory) {
        if (trajectory == null || trajectory.isEmpty()) {
            return null;
        }
        return GSON.toJson(trajectory);
    }

    /** 文本 */
    private static String text(JsonObject entry, String field) {
        return entry.get(field) == null || entry.get(field).isJsonNull() ? null : entry.get(field).getAsString();
    }

    /**
     * 回放键：system 与 user 内容哈希（null 归一为空串；截断口径由录制侧 PromptTexts 保证一致）
     */
    public static String keyOf(String system, String user) {
        return sha256(nullSafe(system) + "␟" + nullSafe(user));
    }

    /** 回放键（支持 L2 工具轨迹）：trajectoryKey 为空时退化为 L1 键，保持历史录制兼容 */
    public static String keyOf(String system, String user, String trajectoryKey) {
        if (trajectoryKey == null || trajectoryKey.isEmpty()) {
            return keyOf(system, user);
        }
        return sha256(nullSafe(system) + "␟" + nullSafe(user) + "␟" + trajectoryKey);
    }

    /** 按 Prompt 计算完整回放键（包级复用，保证未命中报错与查找键一致） */
    static String keyOf(Prompt prompt) {
        return keyOf(PromptTexts.systemOf(prompt), PromptTexts.userOf(prompt),
                trajectoryKeyOf(PromptTexts.toolTrajectoryOf(prompt)));
    }

    /** 空安全 */
    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    /** SHA256 */
    private static String sha256(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // SHA-256 标准算法必然存在；防御性退化
            return String.valueOf(content.hashCode());
        }
    }

    /** 大小 */
    public int size() {
        return index.size();
    }

    /** 判断是否拥有 */
    public boolean has(String system, String user) {
        return index.containsKey(keyOf(system, user));
    }

    /**
     * 按声明的 (system, user) 查找回放条目；未命中返回 null
     */
    public RecordedCall find(String system, String user) {
        Entry entry = index.get(keyOf(system, user));
        return entry == null ? null : toPublic(entry);
    }

    /**
     * 回放热路径：直接以 Prompt 计算 (system, user[, messages]) 后查询（键抽取与录制同源）
     */
    public RecordedCall find(Prompt prompt) {
        Entry entry = index.get(keyOf(prompt));
        return entry == null ? null : toPublic(entry);
    }

    /** 转换为公开 */
    private static RecordedCall toPublic(Entry entry) {
        return new RecordedCall(entry.agent(), entry.response(), entry.tokens(), entry.model(), entry.toolCalls());
    }
}
