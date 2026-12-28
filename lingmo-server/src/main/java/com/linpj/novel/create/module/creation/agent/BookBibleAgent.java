package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.bookcreation.chapter.BookBibleService.BookBibleGenerationContext;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.ModelCallRecorder;

/**
 * 设定集生成 Agent（P1）：依据书名/简介/世界观生成设定草稿。
 * 只产草稿；应用落地由作者确认后由 BookBibleService.apply 执行。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookBibleAgent {
    /** 对话 */
    private final ChatClient chat;
    /** 转换器 */
    private final BeanOutputConverter<BookBibleContent> converter = new BeanOutputConverter<>(BookBibleContent.class);
    /** 网关 */
    private final LlmGateway gateway;
    /** 日志 */
    private final ModelCallLog log;

    public BookBibleAgent(LlmGateway gateway, ModelCallLog log) {
        this.gateway = gateway;
        this.log = log;
        this.chat = ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER), "BOOK_BIBLE", log);
    }

    /** 生成 */
    public BookBibleContent generate(BookBibleGenerationContext context) {
        return generate(context, null);
    }

    /** 生成 */
    public BookBibleContent generate(BookBibleGenerationContext context, ModelRef ref) {
        var response = clientFor(ref).prompt()
                .system(PromptLibrary.text("book.bible.system"))
                .user(JsonUtil.toJson(context) + "\n\n" + converter.getFormat())
                .call()
                .chatResponse();
        String text = WriterAgent.extractText(response);
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("设定集模型返回空响应");
        }
        return converter.convert(text);
    }

    /** 客户端 */
    private ChatClient clientFor(ModelRef ref) {
        if (ref == null || ref.isPlatform()) {
            return chat;
        }
        return ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER, ref), "BOOK_BIBLE", log);
    }
}
