package com.linpj.novel.create.module.creation.pipeline.model;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * authorDirective（作者判断，章节 HITL）透传链测试：
 * 前端提交的作者指令必须经 PipelineRequest 与异步消息原样抵达 Writer，且不混入 userInput。
 */
class AuthorDirectiveTest {

    @Test
    void pipelineRequestCarriesAuthorDirective() {
        var frontend = new AiChatRequest();
        frontend.setBookId(7L);
        frontend.setUserInput("正文原稿");
        frontend.setAuthorDirective("优先修复季节矛盾");

        var request = PipelineRequest.from(frontend);

        assertEquals("优先修复季节矛盾", request.getAuthorDirective());
        assertEquals("正文原稿", request.getUserInput(), "作者指令不得混入正文输入");
    }

    @Test
    void nullDirectiveStaysNull() {
        var frontend = new AiChatRequest();
        frontend.setBookId(7L);
        assertNull(PipelineRequest.from(frontend).getAuthorDirective());
    }

    @Test
    void asyncMessageRoundTripsDirective() {
        var request = new PipelineRequest();
        request.setBookId(7L);
        request.setMode(CreationMode.STANDARD);
        request.setUserInput("正文");
        request.setAuthorDirective("保留章尾铜铃");

        var restored = AsyncCreationTaskMessage.of(12L, request).toRequest();

        assertEquals("保留章尾铜铃", restored.getAuthorDirective(), "异步崩溃恢复时作者指令不得丢失");
    }
}
