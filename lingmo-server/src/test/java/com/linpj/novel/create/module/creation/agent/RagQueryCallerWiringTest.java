package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.config.properties.PipelineCriticModelProperties;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.RagAdvisorFactory;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 9 调用侧接线测试：验证 {@link WriterAgent} 与 {@link CriticAgent}
 * 实际将纯净检索查询挂载到 {@link RagAdvisorFactory#RAG_QUERY_PARAM}，
 * 避免重写原稿、设定基准与 JSON Schema 噪声污染召回。
 */
class RagQueryCallerWiringTest {

    private RagAdvisorFactory enabledRagFactory(RetrievalRouter router) {
        RagAdvisorFactory factory = new RagAdvisorFactory(mock(VectorStore.class), router);
        ReflectionTestUtils.setField(factory, "ragEnabled", true);
        ReflectionTestUtils.setField(factory, "embeddingApiKey", "sk-real-key-123");
        return factory;
    }

    private MessageWindowChatMemory memory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(10)
                .build();
    }

    private ChapterOutline sampleOutline() {
        ChapterOutline outline = new ChapterOutline();
        outline.setChapterTitle("雨夜入关");
        Scene first = new Scene();
        first.setLocation("北城关口");
        first.setConflict("林砚身份被守卫盘查");
        first.setOutcome("出示旧令牌惊险过关");
        Scene blank = new Scene();
        blank.setLocation("   ");
        blank.setConflict(null);
        blank.setOutcome("");
        outline.setScenes(List.of(first, blank));
        return outline;
    }

    @Test
    void writerBuildRagQueryHandlesNullOutlineBlankFieldsAndSchemaNoise() {
        WriterContext empty = new WriterContext();
        assertEquals("", WriterAgent.buildRagQuery(empty));

        WriterContext blank = new WriterContext();
        ChapterOutline blankOutline = new ChapterOutline();
        blankOutline.setChapterTitle("   ");
        blankOutline.setScenes(Arrays.asList(null, new Scene()));
        blank.setOutline(blankOutline);
        blank.setUserInput("   \n  ");
        assertEquals("", WriterAgent.buildRagQuery(blank));

        WriterContext rich = new WriterContext();
        ChapterOutline outlineWithNullScene = sampleOutline();
        outlineWithNullScene.setScenes(Arrays.asList(outlineWithNullScene.getScenes().get(0), null,
                outlineWithNullScene.getScenes().get(1)));
        rich.setOutline(outlineWithNullScene);
        rich.setUserInput("  让顾昭在城墙暗处现身。\n\n"
                + "Your response should be in JSON format.\n"
                + "Here is the JSON Schema instance your output must adhere to:\n"
                + "```{\"type\":\"object\"}```");

        String query = WriterAgent.buildRagQuery(rich);
        assertEquals("""
                雨夜入关
                北城关口
                林砚身份被守卫盘查
                出示旧令牌惊险过关
                让顾昭在城墙暗处现身。""", query);
        assertFalse(query.contains("Your response should be in JSON format"));
        assertFalse(query.contains("JSON Schema"));
    }

    @Test
    void writerRewriteMountsRefinedRagQueryExcludingRewriteDraftAndSchema() {
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(Prompt.class)))
                .thenReturn(Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("修订正文"))))));
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);

        RetrievalRouter router = mock(RetrievalRouter.class);
        when(router.retrieve(eq(9L), any(String.class), eq(6)))
                .thenReturn(List.of(new RetrievalRouter.Evidence(1L, 2L, null, 1, "SETTING", "旧令牌背景。", null)));

        WriterAgent writer = new WriterAgent(gateway, memory(), enabledRagFactory(router));
        WriterContext context = new WriterContext();
        context.setBookId(9L);
        context.setChapterId(12L);
        context.setTitle("霜刃行");
        context.setRagTopLimit(6);
        context.setOutline(sampleOutline());
        context.setUserInput("保留紧张氛围。\n\nYour response should be in JSON format.\n```{\"type\":\"object\"}```");

        String rewriteDraft = "独有重写原稿噪声词_XYZ_不得进入RAG查询";
        ReviewReport review = new ReviewReport();
        writer.rewrite(context, rewriteDraft, review, 1, chunk -> { });

        ArgumentCaptor<String> routerQueryCaptor = ArgumentCaptor.forClass(String.class);
        verify(router).retrieve(eq(9L), routerQueryCaptor.capture(), eq(6));
        String ragQuery = routerQueryCaptor.getValue();
        assertEquals(WriterAgent.buildRagQuery(context), ragQuery);
        assertTrue(ragQuery.contains("雨夜入关"));
        assertTrue(ragQuery.contains("北城关口"));
        assertTrue(ragQuery.contains("保留紧张氛围。"));
        assertFalse(ragQuery.contains(rewriteDraft), "重写原稿不得进入 Writer RAG_QUERY_PARAM");
        assertFalse(ragQuery.contains("Your response should be in JSON format"), "Schema 噪声不得进入检索查询");

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(promptCaptor.capture());
        String finalUserPrompt = promptCaptor.getValue().getUserMessage().getText();
        assertTrue(finalUserPrompt.contains(rewriteDraft), "原始 userPrompt 仍须完整携带重写原稿");
        assertTrue(finalUserPrompt.contains("旧令牌背景。"), "检索证据须以数据区注入 userPrompt");
    }

    @Test
    void criticReviewMountsFullPureDraftExcludingSettingsAndJsonSchema() {
        String reply = "{\"approved\":true,\"overallScore\":8,\"summary\":\"ok\",\"issues\":[]}";
        ChatModel model = mock(ChatModel.class);
        when(model.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(reply)))));
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.PIPELINE)).thenReturn(model);
        when(gateway.chatModel(ModelTask.CRITIC)).thenReturn(model);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(model);

        RetrievalRouter router = mock(RetrievalRouter.class);
        when(router.retrieve(eq(15L), any(String.class), eq(null)))
                .thenReturn(List.of(new RetrievalRouter.Evidence(3L, 4L, null, 2, "SETTING", "顾昭佩剑设定。", null)));

        CriticAgent critic = new CriticAgent(gateway, enabledRagFactory(router), mock(ModelCallLog.class),
                new PipelineCriticModelProperties(), "sk-main", "https://example.invalid");

        String longPureDraft = "风雪压境。".repeat(260) + "顾昭拔出赤霄剑。";
        assertTrue(longPureDraft.length() > RagAdvisorFactory.MAX_EMBEDDING_QUERY_CHARS);
        String worldNoise = "世界观独有噪声词_WORLD_999";
        String charNoise = "角色卡独有噪声词_CHAR_888";

        CriticContext context = new CriticContext();
        context.setBookId(15L);
        context.setDraft(longPureDraft);
        context.setWorldSetting(worldNoise);
        context.setCharacterInfo(charNoise);

        CriticAgent.ReviewResult result = critic.review(context);
        assertTrue(result.report().isApproved());

        ArgumentCaptor<String> routerQueryCaptor = ArgumentCaptor.forClass(String.class);
        verify(router).retrieve(eq(15L), routerQueryCaptor.capture(), eq(null));
        String ragQuery = routerQueryCaptor.getValue();
        assertEquals(longPureDraft, ragQuery, "CriticAgent.review 须将完整纯净正文作为 RAG_QUERY_PARAM");
        assertFalse(ragQuery.contains(worldNoise), "worldSetting 不得进入 Critic RAG_QUERY_PARAM");
        assertFalse(ragQuery.contains(charNoise), "characterInfo 不得进入 Critic RAG_QUERY_PARAM");
        assertFalse(ragQuery.contains("Your response should be in JSON format"), "JSON Schema 不得进入 Critic RAG_QUERY_PARAM");

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(promptCaptor.capture());
        String finalUserPrompt = promptCaptor.getValue().getUserMessage().getText();
        assertTrue(finalUserPrompt.contains(worldNoise), "原始 userPrompt 仍须包含世界观设定");
        assertTrue(finalUserPrompt.contains(charNoise), "原始 userPrompt 仍须包含角色卡");
        assertTrue(finalUserPrompt.contains("顾昭佩剑设定。"), "检索结果须注入 userPrompt");
    }
}
