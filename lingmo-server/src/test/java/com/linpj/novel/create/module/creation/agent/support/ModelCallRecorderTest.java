package com.linpj.novel.create.module.creation.agent.support;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.config.properties.PipelineRecordingProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 模型调用录制单元测试（v2.0 设计 6.1：禁用零副作用；启用记录完整调用；失败也记录）
 *
 * @author HL
 */
class ModelCallRecorderTest {

    /** 临时目录（.temp 下按用例隔离；@TempDir 在 Windows 常因进程占用清理失败，改用尽力清理） */
    private Path dir;

    @AfterEach
    void cleanUp() {
        if (dir == null) {
            return;
        }
        try {
            Files.walk(dir.getParent())
                    .sorted(java.util.Comparator.reverseOrder())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                            // 文件被占用时容忍残留（.temp 区，gitignored）
                        }
                    });
        } catch (IOException ignored) {
        }
    }

    private PipelineRecordingProperties props(boolean enabled) {
        dir = Paths.get(".temp", "test-recordings", UUID.randomUUID().toString());
        PipelineRecordingProperties properties = new PipelineRecordingProperties();
        properties.setEnabled(enabled);
        properties.setDir(dir.toString());
        return properties;
    }

    private ChatClientRequest systemUserRequest() {
        List<Message> messages = List.of(new SystemMessage("系统提示文本"), new UserMessage("用户提示文本"));
        return ChatClientRequest.builder()
                .prompt(new Prompt(messages))
                .context(new HashMap<>())
                .build();
    }

    private ChatClientResponse response(String text) {
        ChatResponse chatResponse = new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        return ChatClientResponse.builder()
                .chatResponse(chatResponse)
                .context(new HashMap<>())
                .build();
    }

    @Test
    void 禁用录制_零副作用透传() {
        ModelCallLog callLog = new ModelCallLog(props(false));
        ModelCallRecorder recorder = new ModelCallRecorder("PLANNER", callLog);
        ChatClientResponse expected = response("ok");
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenReturn(expected);

        ChatClientResponse actual = recorder.adviseCall(systemUserRequest(), chain);

        assertSame(expected, actual, "透传原响应");
        assertFalse(Files.exists(dir), "禁用时不得创建任何文件");
    }

    @Test
    void 启用录制_成功调用记录完整字段() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("CRITIC", callLog);
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenReturn(response("审查通过"));

        ChatClientResponse returned = recorder.adviseCall(systemUserRequest(), chain);
        assertNotNull(returned);

        Path file = dir.resolve("recordings.jsonl");
        assertTrue(Files.exists(file), "JSONL 已落盘");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1, lines.size());
        JsonObject entry = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("CRITIC", entry.get("agent").getAsString());
        assertEquals("系统提示文本", entry.get("system").getAsString());
        assertEquals("用户提示文本", entry.get("user").getAsString());
        assertEquals("审查通过", entry.get("response").getAsString());
        assertNotNull(entry.get("ts"));
        assertNotNull(entry.get("elapsedMs"));
        assertTrue(entry.get("error").isJsonNull(), "成功调用 error 为 null");
    }

    @Test
    void 启用录制_失败调用记录error且原样抛出() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("EXTRACTION", callLog);
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenThrow(new IllegalStateException("网关超时"));

        ChatClientRequest request = systemUserRequest();
        assertThrows(IllegalStateException.class, () -> recorder.adviseCall(request, chain));

        Path file = dir.resolve("recordings.jsonl");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1, lines.size());
        JsonObject entry = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("EXTRACTION", entry.get("agent").getAsString());
        assertTrue(entry.get("error").getAsString().contains("网关超时"));
        assertTrue(entry.get("response").isJsonNull(), "失败调用 response 为 null");
    }

    @Test
    void L2工具调用_录制轨迹与ToolCall并可经ReplayChatModel精确回放() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("CRITIC_L2", callLog);

        AssistantMessage.ToolCall priorCall = new AssistantMessage.ToolCall(
                "call_0", "function", "wiki_get", "{\"entity\":\"林砚\"}");
        AssistantMessage assistantWithCall = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(priorCall))
                .build();
        ToolResponseMessage toolResp = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse(
                        "call_0", "wiki_get", "{\"role\":\"主角\"}")))
                .build();
        Prompt l2Prompt = new Prompt(List.of(
                new SystemMessage("L2 审查系统提示"),
                new UserMessage("请审查本章"),
                assistantWithCall,
                toolResp,
                new UserMessage("请继续下一步")));
        ChatClientRequest request = ChatClientRequest.builder()
                .prompt(l2Prompt)
                .context(new HashMap<>())
                .build();

        AssistantMessage.ToolCall returnedCall = new AssistantMessage.ToolCall(
                "call_1", "function", "canon_query", "{\"type\":\"TIMELINE\"}");
        ChatResponse chatResponse = new ChatResponse(List.of(new Generation(
                AssistantMessage.builder().content("").toolCalls(List.of(returnedCall)).build())));
        ChatClientResponse clientResponse = ChatClientResponse.builder()
                .chatResponse(chatResponse)
                .context(new HashMap<>())
                .build();

        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenReturn(clientResponse);

        recorder.adviseCall(request, chain);

        // 再录一条相同 system/user 但不同工具历史的步骤，验证不会键碰撞
        ToolResponseMessage differentToolResp = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse(
                        "call_0", "wiki_get", "{\"role\":\"反派\"}")))
                .build();
        Prompt secondL2Prompt = new Prompt(List.of(
                new SystemMessage("L2 审查系统提示"),
                new UserMessage("请审查本章"),
                assistantWithCall,
                differentToolResp,
                new UserMessage("请继续下一步")));
        ChatClientRequest secondRequest = ChatClientRequest.builder()
                .prompt(secondL2Prompt)
                .context(new HashMap<>())
                .build();
        when(chain.nextCall(any())).thenReturn(response("第二步终判"));
        recorder.adviseCall(secondRequest, chain);

        Path file = dir.resolve("recordings.jsonl");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(2, lines.size());

        JsonObject firstEntry = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertTrue(firstEntry.has("messages") && firstEntry.get("messages").isJsonArray(), "L2 录制必须包含 messages 轨迹");
        JsonArray messages = firstEntry.getAsJsonArray("messages");
        assertEquals(5, messages.size());
        assertEquals("ASSISTANT", messages.get(2).getAsJsonObject().get("type").getAsString());
        assertEquals("TOOL", messages.get(3).getAsJsonObject().get("type").getAsString());
        assertTrue(firstEntry.has("toolCalls") && firstEntry.get("toolCalls").isJsonArray(), "L2 响应必须录制 toolCalls");
        JsonObject recordedToolCall = firstEntry.getAsJsonArray("toolCalls").get(0).getAsJsonObject();
        assertEquals("call_1", recordedToolCall.get("id").getAsString());
        assertEquals("function", recordedToolCall.get("type").getAsString());
        assertEquals("canon_query", recordedToolCall.get("name").getAsString());
        assertEquals("{\"type\":\"TIMELINE\"}", recordedToolCall.get("arguments").getAsString());

        ModelReplay replay = ModelReplay.load(file);
        assertEquals(2, replay.size(), "不同工具历史的两条 L2 步骤不得键碰撞");
        ReplayChatModel replayModel = new ReplayChatModel(replay);

        ChatResponse replayedFirst = replayModel.call(l2Prompt);
        AssistantMessage outFirst = replayedFirst.getResult().getOutput();
        assertTrue(outFirst.hasToolCalls());
        assertEquals(List.of(returnedCall), outFirst.getToolCalls());

        ChatResponse replayedSecond = replayModel.call(secondL2Prompt);
        assertFalse(replayedSecond.getResult().getOutput().hasToolCalls());
        assertEquals("第二步终判", replayedSecond.getResult().getOutput().getText());
    }

    @Test
    void L2响应文本为null且含toolCalls时正常录制并可经ReplayChatModel回放() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("CRITIC_L2", callLog);

        Prompt prompt = new Prompt(List.of(
                new SystemMessage("L2 审查系统提示"),
                new UserMessage("请核查时间线")));
        ChatClientRequest request = ChatClientRequest.builder()
                .prompt(prompt)
                .context(new HashMap<>())
                .build();

        AssistantMessage.ToolCall toolCall = new AssistantMessage.ToolCall(
                "call_null_resp", "function", "wiki_get", "{\"entity\":\"顾昭\"}");
        ChatResponse chatResponse = new ChatResponse(List.of(new Generation(
                AssistantMessage.builder().content(null).toolCalls(List.of(toolCall)).build())));
        ChatClientResponse clientResponse = ChatClientResponse.builder()
                .chatResponse(chatResponse)
                .context(new HashMap<>())
                .build();

        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenReturn(clientResponse);

        recorder.adviseCall(request, chain);

        Path file = dir.resolve("recordings.jsonl");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1, lines.size());
        JsonObject entry = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertTrue(entry.get("response").isJsonNull(), "content 为 null 时 JSONL 应显式记录 response:null");
        assertTrue(entry.has("toolCalls") && entry.getAsJsonArray("toolCalls").size() == 1);

        ModelReplay replay = ModelReplay.load(file);
        assertEquals(1, replay.size(), "response:null 且 toolCalls 非空的 L2 条目必须保留在回放索引中");
        ReplayChatModel replayModel = new ReplayChatModel(replay);

        ChatResponse replayed = replayModel.call(prompt);
        AssistantMessage output = replayed.getResult().getOutput();
        assertTrue(output.hasToolCalls());
        assertEquals(List.of(toolCall), output.getToolCalls());
        assertEquals("", output.getText());
    }

    @Test
    void 同时多次调用_追加写入互不覆盖() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("PLANNER", callLog);
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenReturn(response("稿一"), response("稿二"));

        recorder.adviseCall(systemUserRequest(), chain);
        recorder.adviseCall(systemUserRequest(), chain);

        List<String> lines = Files.readAllLines(dir.resolve("recordings.jsonl"), StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertEquals("稿一", JsonParser.parseString(lines.get(0)).getAsJsonObject().get("response").getAsString());
        assertEquals("稿二", JsonParser.parseString(lines.get(1)).getAsJsonObject().get("response").getAsString());
        // Mockito 交互完整性自检
        Mockito.verify(chain, Mockito.times(2)).nextCall(any());
    }

    @Test
    void 流式调用_聚合增量响应并在完成时落盘一条记录() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("WRITER", callLog);
        StreamAdvisorChain chain = mock(StreamAdvisorChain.class);
        when(chain.nextStream(any())).thenReturn(
                reactor.core.publisher.Flux.just(response("第一段"), response("第二段")));

        List<ChatClientResponse> chunks = recorder
                .adviseStream(systemUserRequest(), chain)
                .collectList()
                .block();

        assertNotNull(chunks);
        assertEquals(2, chunks.size(), "流式响应块必须原样透传");

        Path file = dir.resolve("recordings.jsonl");
        assertTrue(Files.exists(file), "流式调用必须落盘");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1, lines.size(), "聚合后只记录一条，避免每个 chunk 一行");
        JsonObject entry = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("WRITER", entry.get("agent").getAsString());
        assertEquals("系统提示文本", entry.get("system").getAsString());
        assertEquals("用户提示文本", entry.get("user").getAsString());
        assertEquals("第一段第二段", entry.get("response").getAsString(), "记录聚合后的完整响应文本");
        assertTrue(entry.get("error").isJsonNull());
    }

    @Test
    void 流式调用_失败记录error并原样传播() throws IOException {
        ModelCallLog callLog = new ModelCallLog(props(true));
        ModelCallRecorder recorder = new ModelCallRecorder("WRITER", callLog);
        StreamAdvisorChain chain = mock(StreamAdvisorChain.class);
        when(chain.nextStream(any())).thenReturn(
                reactor.core.publisher.Flux.error(new IllegalStateException("流式中断")));

        assertThrows(IllegalStateException.class,
                () -> recorder.adviseStream(systemUserRequest(), chain).collectList().block());

        Path file = dir.resolve("recordings.jsonl");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals(1, lines.size());
        JsonObject entry = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("WRITER", entry.get("agent").getAsString());
        assertTrue(entry.get("error").getAsString().contains("流式中断"));
    }
}
