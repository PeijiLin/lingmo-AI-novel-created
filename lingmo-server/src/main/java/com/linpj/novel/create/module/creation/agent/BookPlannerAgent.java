package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanExtensionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanningContext;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.ModelCallRecorder;
import com.linpj.novel.create.module.creation.agent.support.StructuredOutputs;

/** 书籍规划器智能体 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlannerAgent {
    /** 对话 */
    private final ChatClient chat;
    /** 转换器 */
    private final BeanOutputConverter<BookPlanContent> converter = new BeanOutputConverter<>(BookPlanContent.class);
    /** 网关 */
    private final LlmGateway gateway;
    /** 日志 */
    private final ModelCallLog log;
    /** 是否开启 OpenAI 兼容 JSON_OBJECT 模式（默认关闭） */
    private boolean jsonObjectModeEnabled = false;

    /** JSON_OBJECT 模式开关 setter 注入 */
    @Autowired
    void setJsonObjectModeEnabled(
            @Value("${novel.llm.structured-output.json-object-mode:false}") boolean jsonObjectModeEnabled) {
        this.jsonObjectModeEnabled = jsonObjectModeEnabled;
    }

    public BookPlannerAgent(LlmGateway gateway, ModelCallLog log) {
        this.gateway = gateway;
        this.log = log;
        this.chat = ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER), "BOOK_PLANNING", log);
    }

    /** 平台引用复用构造期客户端；用户自配引用经网关 (BOOK_LEDGER, ref) 现建。 */
    private ChatClient clientFor(ModelRef ref) {
        if (ref == null || ref.isPlatform()) {
            return chat;
        }
        return ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER, ref), "BOOK_PLANNING", log);
    }

    /** 生成 */
    public BookPlanContent generate(BookInfo book, Intent intent, BookPlanContent source, BookPlanningContext context) {
        return generate(book, intent, source, context, null);
    }

    /** 生成 */
    public BookPlanContent generate(BookInfo book, Intent intent, BookPlanContent source, BookPlanningContext context,
                                    ModelRef ref) {
        ChatClient.ChatClientRequestSpec spec = clientFor(ref).prompt()
                .system(PromptLibrary.text("book.planner.system"))
                .user(JsonUtil.toJson(new PlanningContext(book.getBookName(), book.getBookDesc(),
                        book.getWorldSetting(), intent, source, context)) + "\n\n" + converter.getFormat());
        StructuredOutputs.applyJsonObjectModeIfEnabled(spec, jsonObjectModeEnabled);
        var response = spec.call().chatResponse();
        String text = WriterAgent.extractText(response);
        return StructuredOutputs.parseOrThrow(converter, text, "整书规划");
    }

    /** 计划制定上下文记录类 */
    private record PlanningContext(String title, String description, String worldSetting, Intent intent,
                                   BookPlanContent sourcePlan, BookPlanningContext continuity) {
    }

    /**
     * 扩展章段：只生成 appendFrom–appendTo 的新章节卡，已有章卡由服务端保留。
     */
    public BookPlanContent extend(BookInfo book, Intent intent, BookPlanContent source,
                                  BookPlanExtensionContext extension, ModelRef ref) {
        int count = extension.appendTo() - extension.appendFrom() + 1;
        ChatClient.ChatClientRequestSpec spec = clientFor(ref).prompt()
                .system(PromptLibrary.text("book.planner.extend-system"))
                .user(JsonUtil.toJson(new ExtensionPlanningContext(book.getBookName(), book.getBookDesc(),
                        book.getWorldSetting(), intent, source, extension, count)) + "\n\n" + converter.getFormat());
        StructuredOutputs.applyJsonObjectModeIfEnabled(spec, jsonObjectModeEnabled);
        var response = spec.call().chatResponse();
        String text = WriterAgent.extractText(response);
        return StructuredOutputs.parseOrThrow(converter, text, "扩展规划");
    }

    /** 扩展计划制定上下文记录类 */
    private record ExtensionPlanningContext(String title, String description, String worldSetting, Intent intent,
                                            BookPlanContent sourcePlan, BookPlanExtensionContext extension, int count) {
    }
}
