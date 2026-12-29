package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import com.linpj.novel.create.common.prompt.PromptLibrary;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.VolumeSummary;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumePlanContent;
import com.linpj.novel.create.module.creation.pojo.BookPlanVo;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.ModelCallRecorder;
import com.linpj.novel.create.module.creation.agent.support.StructuredOutputs;

/**
 * L1 卷细化 Agent：只细化当前卷的章节卡，不改写全书主线、锁定约束与后续卷概要。
 *
 * <p>产出与规划同构（章节卡带稳定章键的位置由服务端改写），编排器负责校验章数、
 * 替换区间并推进规划版本。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookVolumePlannerAgent {
    /** 对话 */
    private final ChatClient chat;
    /** 转换器 */
    private final BeanOutputConverter<VolumePlanContent> converter = new BeanOutputConverter<>(VolumePlanContent.class);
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

    public BookVolumePlannerAgent(LlmGateway gateway, ModelCallLog log) {
        this.gateway = gateway;
        this.log = log;
        this.chat = ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER), "BOOK_VOLUME_PLANNING", log);
    }

    /** 平台引用复用构造期客户端；用户自配引用经网关 (BOOK_LEDGER, ref) 现建。 */
    private ChatClient clientFor(ModelRef ref) {
        if (ref == null || ref.isPlatform()) {
            return chat;
        }
        return ChatClientFactory.recorded(gateway.chatModel(ModelTask.BOOK_LEDGER, ref), "BOOK_VOLUME_PLANNING", log);
    }

    /** 生成 */
    public VolumePlanContent generate(BookInfo book, BookPlanVo plan, VolumeSummary volume) {
        return generate(book, plan, volume, null);
    }

    /** 生成 */
    public VolumePlanContent generate(BookInfo book, BookPlanVo plan, VolumeSummary volume, ModelRef ref) {
        ChatClient.ChatClientRequestSpec spec = clientFor(ref).prompt()
                .system(PromptLibrary.text("book.volume-planner.system"))
                .user(JsonUtil.toJson(new Material(book.getBookName(), book.getBookDesc(), book.getWorldSetting(),
                        plan.intent(), plan.content() == null ? null : plan.content().mainPlot(),
                        plan.content() == null ? null : plan.content().endingDirection(), volume,
                        plan.content() == null ? List.of() : plan.content().volumes().stream()
                                .filter(item -> !item.equals(volume)).toList(),
                        plan.content() == null ? List.of() : plan.content().chapters().stream()
                                .filter(card -> card.targetWords() != null).limit(3).toList()))
                        + "\n\n" + converter.getFormat());
        StructuredOutputs.applyJsonObjectModeIfEnabled(spec, jsonObjectModeEnabled);
        var response = spec.call().chatResponse();
        String text = WriterAgent.extractText(response);
        return StructuredOutputs.parseOrThrow(converter, text, "卷细化");
    }

    /** Material记录类 */
    private record Material(String title, String description, String worldSetting, Object intent,
                            String mainPlot, String endingDirection, VolumeSummary volume,
                            List<VolumeSummary> otherVolumes, List<BookPlanContent.ChapterCard> sampleChapters) {}
}
