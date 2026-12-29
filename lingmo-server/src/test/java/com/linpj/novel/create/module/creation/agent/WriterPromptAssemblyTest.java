package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.context.PromptAssembler;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.Issue;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import reactor.core.publisher.Flux;

/**
 * Writer 装配 parity 测试（P1 Task 2）：同一 Context 下旧拼接与装配器输出逐字全等，
 * 且装配模式回填 manifest。捕获最终 Prompt（与 WriterAgentResumeTest 同法）。
 */
class WriterPromptAssemblyTest {

    /** 桩模型：记录最后一次 Prompt 并返回单 chunk */
    private static final class CapturingModel {
        private final ChatModel model = mock(ChatModel.class);
        private final ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);

        /** 构造并桩好流响应 */
        CapturingModel() {
            var response = new ChatResponse(List.of(new Generation(new AssistantMessage("正文片段。"))));
            when(model.stream(any(Prompt.class))).thenReturn(Flux.just(response));
        }

        /** 校验并取出捕获的 Prompt 文本（全部消息拼接） */
        String capturedText() {
            org.mockito.Mockito.verify(model, org.mockito.Mockito.atLeastOnce()).stream(captor.capture());
            StringBuilder sb = new StringBuilder();
            for (Message message : captor.getAllValues().get(captor.getAllValues().size() - 1).getInstructions()) {
                sb.append(message.getText()).append('\n');
            }
            return sb.toString();
        }

        /** 校验并取出捕获的最后一次 Prompt 对象 */
        Prompt capturedPrompt() {
            org.mockito.Mockito.verify(model, org.mockito.Mockito.atLeastOnce()).stream(captor.capture());
            return captor.getAllValues().get(captor.getAllValues().size() - 1);
        }
    }

    /** 按模式构造 WriterAgent（assembler=null 为旧拼接路径） */
    private WriterAgent agent(CapturingModel capturing, PromptAssembler assembler) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(capturing.model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(capturing.model);
        var memory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
        return assembler == null ? new WriterAgent(gateway, memory, null)
                : new WriterAgent(gateway, memory, null, assembler, true);
    }

    /** 全字段写作上下文（触发全部 system 块与大纲渲染） */
    private WriterContext fullContext() {
        var context = new WriterContext();
        context.setChapterId(1L);
        context.setTitle("测试书");
        context.setUserInput("写第一章对峙");
        context.setCreationType("续写");
        context.setWorldSetting("架空都市，宗门林立");
        context.setCharacterInfo("林岸：左臂中弹，恢复期");
        context.setStoryDigest("上一章林岸出院");
        context.setActivePlotThreads("悬念：谁泄露了行踪");
        context.setStyle("冷峻写实");
        var scene = new Scene();
        scene.setLocation("废弃钢厂");
        scene.setConflict("对峙");
        scene.setOutcome("林岸脱身");
        var outline = new ChapterOutline();
        outline.setChapterTitle("第一章");
        outline.setScenes(List.of(scene));
        context.setOutline(outline);
        return context;
    }

    @Test
    void writePromptParityBetweenLegacyAndAssembler() {
        var legacyModel = new CapturingModel();
        agent(legacyModel, null).write(fullContext(), chunk -> { });
        var legacyText = legacyModel.capturedText();

        var assemblerModel = new CapturingModel();
        var context = fullContext();
        agent(assemblerModel, new PromptAssembler()).write(context, chunk -> { });

        assertEquals(legacyText, assemblerModel.capturedText(), "装配模式输出须与旧拼接逐字一致");
        assertNotNull(context.getPromptManifest(), "装配模式须回填 manifest");
        assertEquals("writer", context.getPromptManifest().agent());
        assertTrue(context.getPromptManifest().sections().stream().anyMatch(s -> s.id().equals("book.world")));
        assertTrue(context.getPromptManifest().sections().stream().anyMatch(s -> s.id().equals("contract.rules")));
        assertTrue(context.getPromptManifest().sections().stream().anyMatch(s -> s.id().equals("chapter.outline")));
    }

    @Test
    void assemblerModeDoesNotUseChatMemory() {
        // 装配开时不挂记忆 advisor：mock 记忆从不被读写，写作仍成功（显式上下文已携带连续性）
        var capturing = new CapturingModel();
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(capturing.model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(capturing.model);
        var memory = mock(org.springframework.ai.chat.memory.MessageWindowChatMemory.class);
        var writer = new WriterAgent(gateway, memory, null, new PromptAssembler(), true);

        var result = writer.write(fullContext(), chunk -> { });

        assertNotNull(result);
        org.mockito.Mockito.verify(memory, org.mockito.Mockito.never()).get(any(String.class));
        org.mockito.Mockito.verify(memory, org.mockito.Mockito.never())
                .add(any(String.class), any(org.springframework.ai.chat.messages.Message.class));
    }

    @Test
    void rewriteAndContinuePromptsParity() {
        var issue = new Issue();
        issue.setSeverity("MEDIUM");
        issue.setType("PACING");
        issue.setProblem("节奏拖沓");
        issue.setSuggestion("压缩描写");
        var review = new ReviewReport();
        review.setIssues(List.of(issue));

        var legacyModel = new CapturingModel();
        agent(legacyModel, null).rewrite(fullContext(), "原稿正文", review, 2, chunk -> { });
        var legacyRewrite = legacyModel.capturedText();

        var assemblerModel = new CapturingModel();
        agent(assemblerModel, new PromptAssembler()).rewrite(fullContext(), "原稿正文", review, 2, chunk -> { });
        assertEquals(legacyRewrite, assemblerModel.capturedText(), "重写 prompt 须逐字一致");

        var legacyContinueModel = new CapturingModel();
        agent(legacyContinueModel, null).continueDraft(fullContext(), "他站在门口。风吹进", 0, review, "原稿正文", 2, chunk -> { });
        var legacyContinue = legacyContinueModel.capturedText();

        var assemblerContinueModel = new CapturingModel();
        agent(assemblerContinueModel, new PromptAssembler())
                .continueDraft(fullContext(), "他站在门口。风吹进", 0, review, "原稿正文", 2, chunk -> { });
        assertEquals(legacyContinue, assemblerContinueModel.capturedText(), "续写（重写变体）prompt 须逐字一致");
    }

    @Test
    void rewriteWithAuthorDirectiveParityBetweenLegacyAndAssembler() {
        var issue = new Issue();
        issue.setSeverity("HIGH");
        issue.setType("INTERNAL_CONTRADICTION");
        issue.setProblem("前后知情状态冲突");
        issue.setSuggestion("统一林岸知情时机");
        var review = new ReviewReport();
        review.setIssues(List.of(issue));

        var legacyContext = fullContext();
        legacyContext.setAuthorDirective("保留钢厂冷雨意象，先交代林岸已察觉埋伏。");
        var legacyModel = new CapturingModel();
        agent(legacyModel, null).rewrite(legacyContext, "原稿正文", review, 1, chunk -> { });
        var legacyPrompt = legacyModel.capturedPrompt();

        var assemblerContext = fullContext();
        assemblerContext.setAuthorDirective("保留钢厂冷雨意象，先交代林岸已察觉埋伏。");
        var assemblerModel = new CapturingModel();
        agent(assemblerModel, new PromptAssembler()).rewrite(assemblerContext, "原稿正文", review, 1, chunk -> { });
        var assemblerPrompt = assemblerModel.capturedPrompt();

        assertEquals(legacyPrompt.getSystemMessage().getText(),
                assemblerPrompt.getSystemMessage().getText(),
                "带 authorDirective 的重写 system prompt 须逐字一致");
        assertEquals(legacyPrompt.getUserMessage().getText(),
                assemblerPrompt.getUserMessage().getText(),
                "带 authorDirective 的重写 user prompt 须逐字一致");
        String userText = assemblerPrompt.getUserMessage().getText();
        int draftPos = userText.indexOf("【原稿】");
        int directivePos = userText.indexOf("【作者修订指令（修改时优先落实，但不得违反系统硬约束）】");
        int issuesPos = userText.indexOf("【责编审查问题清单");
        assertTrue(draftPos >= 0 && draftPos < directivePos && directivePos < issuesPos,
                "call.authorDirective 须位于 call.draft 与 call.issues 之间");
    }
}
