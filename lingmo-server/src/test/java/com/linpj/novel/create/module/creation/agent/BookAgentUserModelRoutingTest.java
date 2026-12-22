package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanningContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.VolumeSummary;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewInput;
import com.linpj.novel.create.module.creation.pojo.BookPlanVo;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;

/**
 * 整书账本通道 Agent（规划/卷细化/卷末审查）的用户模型路由：
 * 带引用调用必须经网关 (BOOK_LEDGER, ref) 重载取用户模型。桩响应文本只求可达
 * 模型调用点，结构化转换结果不做断言（路由是本合同）。
 */
class BookAgentUserModelRoutingTest {

    private static final ModelRef USER_REF =
            new ModelRef(7L, CreationMode.STANDARD, 5L, 2, "user-model-x");

    private ChatModel stubModel(String text) {
        var model = mock(ChatModel.class);
        var response = new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        when(model.call(any(Prompt.class))).thenReturn(response);
        return model;
    }

    private LlmGateway gateway(ChatModel platform, ChatModel user) {
        LlmGateway gateway = mock(LlmGateway.class);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER)).thenReturn(platform);
        when(gateway.chatModel(ModelTask.BOOK_LEDGER, USER_REF)).thenReturn(user);
        return gateway;
    }

    private BookInfo book() {
        var book = new BookInfo();
        book.setId(3L);
        book.setBookName("测试书");
        return book;
    }

    @Test
    void bookPlannerUsesUserModelWhenRefPresent() {
        var gateway = gateway(stubModel("{}"), stubModel("{}"));
        var agent = new BookPlannerAgent(gateway, mock(ModelCallLog.class));
        try {
            agent.generate(book(), mock(Intent.class), null,
                    new BookPlanningContext(1, List.of(), ""), USER_REF);
        } catch (RuntimeException ignored) {
            // 桩 JSON 转换结果不作断言，路由断言在下方
        }
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER, USER_REF);
    }

    @Test
    void bookVolumePlannerUsesUserModelWhenRefPresent() {
        var gateway = gateway(stubModel("{}"), stubModel("{}"));
        var agent = new BookVolumePlannerAgent(gateway, mock(ModelCallLog.class));
        try {
            agent.generate(book(), mock(BookPlanVo.class), mock(VolumeSummary.class), USER_REF);
        } catch (RuntimeException ignored) {
            // 同上：只验路由
        }
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER, USER_REF);
    }

    @Test
    void bookReviewUsesUserModelWhenRefPresent() {
        var gateway = gateway(stubModel("{}"), stubModel("{}"));
        var agent = new BookReviewAgent(gateway, mock(ModelCallLog.class));
        try {
            agent.generate(new VolumeReviewInput(1, 2, true, List.of(), List.of()), USER_REF);
        } catch (RuntimeException ignored) {
            // 同上：只验路由
        }
        verify(gateway).chatModel(ModelTask.BOOK_LEDGER, USER_REF);
    }
}
