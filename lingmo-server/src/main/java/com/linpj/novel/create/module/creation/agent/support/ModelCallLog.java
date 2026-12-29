package com.linpj.novel.create.module.creation.agent.support;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.linpj.novel.create.common.config.properties.PipelineRecordingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.linpj.novel.create.module.creation.agent.WriterAgent;

/**
 * 模型调用录制器：JSONL 落盘，作为回放与 POC 探针（S1/S4/S6）的数据源
 *
 * - 落盘字段：ts / agent / system / user / model / tokens / response / elapsedMs / error / messages / toolCalls
 *   —— 前 9 个字段顺序与口径保持不变；messages/toolCalls 仅在 L2 工具调用场景非空
 * - 写盘失败仅告警不中断管道（录制是观测能力，不参与主链路）
 * - 线程安全：单文件追加写 + 对象锁（Agent 并发调用量级低，无需无锁结构）
 *
 * @author HL
 */
@Component
public class ModelCallLog {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(ModelCallLog.class);

    /** FILENAME */
    private static final String FILE_NAME = "recordings.jsonl";

    /** 配置属性 */
    private final PipelineRecordingProperties properties;
    /** 文件锁定 */
    private final Object fileLock = new Object();
    // serializeNulls：每行字段集稳定（失败调用也有 response:null/error:...），
    // 回放与探针消费端按固定 schema 解析，无需逐行判空键
    private final Gson gson = new GsonBuilder().serializeNulls().create();
    /** 归档器（B0-4：可空——离线装配/单测无 MinIO 环境时零副作用） */
    private final RecordingArchiver archiver;

    /** 兼容构造（无归档：单测/离线装配用） */
    public ModelCallLog(PipelineRecordingProperties properties) {
        this(properties, null);
    }

    /** 生产装配（Spring 唯一注入点）：落盘后异步归档 MinIO */
    @Autowired
    public ModelCallLog(PipelineRecordingProperties properties, RecordingArchiver archiver) {
        this.properties = properties;
        this.archiver = archiver;
    }

    /** 启用 */
    public boolean enabled() {
        return properties.isEnabled();
    }

    /**
     * 记录一次模型调用（成功或失败）。禁用时零副作用。
     *
     * @param agent     调用方标识（PLANNER / CRITIC / POLISHER / EXTRACTION）
     * @param request   请求（含最终 prompt；null 安全）
     * @param response  响应（失败调用为 null）
     * @param elapsedMs 耗时
     * @param error     失败原因（成功为 null）
     */
    public void record(String agent, ChatClientRequest request, ChatClientResponse response,
                       long elapsedMs, Exception error) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            String line = gson.toJson(entry(agent, request, response, elapsedMs, error));
            Path file;
            synchronized (fileLock) {
                Path dir = Paths.get(properties.getDir());
                Files.createDirectories(dir);
                file = dir.resolve(FILE_NAME);
                Files.writeString(file, line + System.lineSeparator(),
                        StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            // B0-4 防丢失层：当日快照异步归档 MinIO（双开关未开时零副作用；失败仅告警）。
            // 在锁外提交：快照读取由归档线程串行执行，与本地下一次追加写共享兼容
            if (archiver != null) {
                archiver.archiveAsync(file);
            }
        } catch (Exception e) {
            // 录制是观测能力：任何失败都不影响创作主链路
            log.warn("模型调用录制失败(不中断管道): {}", e.getMessage());
        }
    }

    /** 组装单行 JSON（字段顺序稳定，便于 jq/awk 消费） */
    private Map<String, Object> entry(String agent, ChatClientRequest request,
                                      ChatClientResponse response, long elapsedMs, Exception error) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ts", Instant.now().toString());
        map.put("agent", agent);
        map.put("system", request == null ? null : PromptTexts.systemOf(request.prompt()));
        map.put("user", request == null ? null : PromptTexts.userOf(request.prompt()));
        map.put("model", modelOf(response));
        map.put("tokens", response == null ? 0L : WriterAgent.usageOf(response.chatResponse()));
        map.put("response", response == null ? null : WriterAgent.extractText(response.chatResponse()));
        map.put("elapsedMs", elapsedMs);
        map.put("error", error == null ? null : error.toString());
        map.put("messages", request == null ? null : PromptTexts.toolTrajectoryOf(request.prompt()));
        map.put("toolCalls", toolCallsOf(response));
        return map;
    }

    /** 抽取响应中的工具调用列表（无工具调用时返回 null，保持纯文本录制精简） */
    private static List<Map<String, String>> toolCallsOf(ChatClientResponse response) {
        if (response == null || response.chatResponse() == null
                || response.chatResponse().getResult() == null
                || response.chatResponse().getResult().getOutput() == null) {
            return null;
        }
        AssistantMessage output = response.chatResponse().getResult().getOutput();
        if (!output.hasToolCalls()) {
            return null;
        }
        List<Map<String, String>> calls = new ArrayList<>();
        for (AssistantMessage.ToolCall tc : output.getToolCalls()) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("id", tc.id());
            item.put("type", tc.type());
            item.put("name", tc.name());
            item.put("arguments", tc.arguments());
            calls.add(item);
        }
        return calls;
    }

    /** 模型标识（响应元数据；网关不回传时为 null） */
    private static String modelOf(ChatClientResponse response) {
        try {
            if (response != null && response.chatResponse() != null
                    && response.chatResponse().getMetadata() != null) {
                return response.chatResponse().getMetadata().getModel();
            }
        } catch (Exception ignored) {
            // 防御：元数据实现不回传时不影响录制
        }
        return null;
    }
}
