package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.pipeline.model.WikiDelta;
import org.springframework.ai.chat.client.ChatClient;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;

import java.util.Objects;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.ModelCallRecorder;

/**
 * 定稿策展 Agent：从章节正文抽取可入正典的叙事事实与关系边（结构化输出）
 *
 * @author HL
 */
@Service
public class WikiCuratorAgent {

    /** 整理结果记录类 */
    public record CurateResult(WikiDelta delta, long tokens) {
    }

    /** 对话客户端 */
    private final ChatClient chatClient;
    /** 转换器 */
    private final BeanOutputConverter<WikiDelta> converter = new BeanOutputConverter<>(WikiDelta.class);

    public WikiCuratorAgent(LlmGateway gateway, ModelCallLog modelCallLog) {
        this.chatClient = ChatClientFactory.recorded(gateway.chatModel(ModelTask.PIPELINE), "WIKI_CURATOR", modelCallLog);
    }

    /** 整理 */
    public CurateResult curate(Long bookId, String chapterTitle, Integer chapterNum, String content) {
        String system = PromptLibrary.text("book.wiki-curator.system");
        String user = "【第" + (chapterNum == null ? "?" : chapterNum) + "章 " + (chapterTitle == null ? "" : chapterTitle)
                + "】\n" + content + "\n\n" + converter.getFormat();

        ChatResponse response = Objects.requireNonNull(chatClient.prompt()
                .system(system).user(user).call().chatResponse(), "Wiki 策展响应为空");
        String json = WriterAgent.extractText(response);
        WikiDelta delta;
        try {
            delta = converter.convert(Objects.requireNonNullElse(json, ""));
        } catch (Exception e) {
            delta = null;
        }
        long tokens = WriterAgent.usageOf(response);
        if (tokens <= 0) {
            tokens = WriterAgent.estimateTokens(json);
        }
        return new CurateResult(delta, tokens);
    }
}
