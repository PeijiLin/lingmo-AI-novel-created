package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewContent;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewInput;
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

/**
 * L5 卷末审查 Agent：只依据逐章摘要包（章节卡、连续性事实、确定性预检提示）做跨章审查，
 * 不读正文全文；每条问题必须给出章序与原文引文，由服务端校验引文真实性。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookReviewAgent {

    /** 对话 */
    private final ChatClient chat;
    /** 转换器 */
    private final BeanOutputConverter<VolumeReviewContent> converter = new BeanOutputConverter<>(VolumeReviewContent.class);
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

    public BookReviewAgent(LlmGateway gateway, ModelCallLog log) {
        this.gateway = gateway;
        this.log = log;
        this.chat = ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER), "BOOK_REVIEW", log);
    }

    /** 平台引用复用构造期客户端；用户自配引用经网关 (BOOK_LEDGER, ref) 现建。 */
    private ChatClient clientFor(ModelRef ref) {
        if (ref == null || ref.isPlatform()) {
            return chat;
        }
        return ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER, ref), "BOOK_REVIEW", log);
    }

    /** 生成 */
    public VolumeReviewContent generate(VolumeReviewInput input) {
        return generate(input, null);
    }

    /** 生成 */
    public VolumeReviewContent generate(VolumeReviewInput input, ModelRef ref) {
        ChatClient.ChatClientRequestSpec spec = clientFor(ref).prompt()
                .system(PromptLibrary.text("book.review.system"))
                .user(JsonUtil.toJson(input) + "\n\n" + converter.getFormat());
        StructuredOutputs.applyJsonObjectModeIfEnabled(spec, jsonObjectModeEnabled);
        var response = spec.call().chatResponse();
        String text = WriterAgent.extractText(response);
        return StructuredOutputs.parseOrThrow(converter, text, "卷末审查");
    }
}
