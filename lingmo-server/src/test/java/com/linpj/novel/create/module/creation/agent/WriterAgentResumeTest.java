package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Writer 断点续写基础测试（Task 1）：阻塞超时抛 WriterTimeoutException，
 * 且半截稿已就地抓进 WriteCapture；非超时异常原样透传不改行为。
 */
class WriterAgentResumeTest {

    /** 按给定流桩构造真实 WriterAgent（短超时注入） */
    private WriterAgent agentWith(Flux<ChatResponse> stream, Duration timeout) {
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(stream);
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        var memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        return new WriterAgent(gateway, memory, null, timeout);
    }

    /** 最小写作上下文：有章节与用户输入、无书籍（跳过 RAG 装配） */
    private WriterContext context() {
        var context = new WriterContext();
        context.setChapterId(1L);
        context.setTitle("测试书");
        context.setUserInput("写第一章");
        return context;
    }

    /** 单 chunk 响应桩 */
    private ChatResponse chunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    void systemPromptRequiresWikiCitationMarkersFromContextOnly() {
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("正文。")));
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        var memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        var agent = new WriterAgent(gateway, memory, null, Duration.ofSeconds(5));

        agent.write(context(), chunkText -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        org.mockito.Mockito.verify(model).stream(captor.capture());
        String system = captor.getValue().getSystemMessage().getText();
        assertTrue(system.contains("[wiki:"), system);
        assertTrue(system.contains("引用正典设定时"), system);
    }

    @Test
    void timeoutThrowsWriterTimeoutExceptionAndCaptureHoldsPartial() {
        var agent = agentWith(Flux.just(chunk("第一段。"), chunk("第二段。")).concatWith(Flux.never()),
                Duration.ofMillis(100));
        var capture = new WriteCapture();

        var ex = assertThrows(WriterTimeoutException.class,
                () -> agent.write(context(), chunkText -> { }, capture));

        assertInstanceOf(TimeoutException.class, ex.getCause());
        assertEquals("第一段。第二段。", capture.text());
    }

    /** 给定 ChatModel 桩构造 WriterAgent（供 Prompt 捕获用例） */
    private WriterAgent agentWithModel(ChatModel model) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);
        var memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        return new WriterAgent(gateway, memory, null, Duration.ofSeconds(5));
    }

    /** 把 Prompt 全部消息文本拼成一段（断言用） */
    private String promptText(Prompt prompt) {
        StringBuilder sb = new StringBuilder();
        for (Message message : prompt.getInstructions()) {
            sb.append(message.getText()).append('\n');
        }
        return sb.toString();
    }

    @Test
    void continueDraftAppendsPrefixAndContinuation() {
        var model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("续写正文。")));
        var agent = agentWithModel(model);

        var result = agent.continueDraft(context(), "他站在门口。风吹进", 120L, null, null, 1, chunkText -> { });

        // 半句"风吹进"被 trimToSentence 裁掉：最终稿、模型入参都用裁剪前缀
        assertEquals("他站在门口。" + "续写正文。", result.text());
        assertEquals(120L + 5L, result.tokens()); // 续写新增 token 无 usage 回传时按正文长度估算
    }

    @Test
    void continueDraftUserPromptCarriesPrefixAndConstraint() {
        var model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("续写正文。")));
        var agent = agentWithModel(model);

        agent.continueDraft(context(), "他站在门口。风吹进", 0L, null, null, 1, chunkText -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        org.mockito.Mockito.verify(model).stream(captor.capture());
        String user = promptText(captor.getValue());
        assertTrue(user.contains("【已生成正文（断点续写，不得重复）】"), user);
        assertTrue(user.contains("他站在门口。"), user);
        assertFalse(user.contains("风吹进"), "裁剪后的半句不得进入模型入参: " + user);
    }

    @Test
    void continueDraftRewriteRoundKeepsIssueList() {
        var model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("修订后文。")));
        var agent = agentWithModel(model);
        var issue = new Issue();
        issue.setSeverity("MEDIUM");
        issue.setType("PACING");
        issue.setProblem("节奏拖沓");
        issue.setSuggestion("压缩描写");
        var review = new ReviewReport();
        review.setIssues(List.of(issue));

        agent.continueDraft(context(), "他站在门口。风吹进", 0L, review, "原稿正文", 2, chunkText -> { });

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        org.mockito.Mockito.verify(model).stream(captor.capture());
        String user = promptText(captor.getValue());
        assertTrue(user.contains("责编审查问题清单"), "重写变体须复用问题清单: " + user);
        assertTrue(user.contains("断点续写，不得重复"), user);
        assertTrue(user.contains("节奏拖沓"), user);
    }

    @Test
    void nonTimeoutFailurePropagatesUnchanged() {
        var agent = agentWith(Flux.error(new RuntimeException("conn refused")), Duration.ofSeconds(5));

        var ex = assertThrows(RuntimeException.class,
                () -> agent.write(context(), chunkText -> { }, new WriteCapture()));

        assertEquals("conn refused", ex.getMessage());
        assertNotEquals(WriterTimeoutException.class, ex.getClass());
    }

    @Test
    void authorDirectiveEntersPromptAsInstructionNotData() {
        var model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(chunk("修订后文。")));
        var agent = agentWithModel(model);
        var context = context();
        context.setAuthorDirective("优先修复季节矛盾，保留章尾铜铃");

        agent.write(context, chunkText -> { }, new WriteCapture());

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        org.mockito.Mockito.verify(model).stream(captor.capture());
        String prompt = promptText(captor.getValue());
        assertTrue(prompt.contains("【作者修订指令（仅本次修订生效）】"), prompt);
        assertTrue(prompt.contains("优先修复季节矛盾"), prompt);
    }
}
