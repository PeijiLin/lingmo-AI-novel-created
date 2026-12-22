package com.linpj.novel.create.module.kb.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * QA #10：能力探测端点只返回布尔，不暴露 key / base-url / 配置文件名。
 */
class KnowledgeBaseControllerTest {

    @Test
    void capabilityOnlyExposesBooleans() throws Exception {
        KnowledgeBaseController controller = new KnowledgeBaseController(null);
        setKey(controller, "chatApiKey", "sk-real-key");
        setKey(controller, "embeddingApiKey", "sk-xxxx");

        BaseResponse<Map<String, Boolean>> resp = controller.capability();

        assertEquals(2, resp.getData().size());
        assertEquals(Boolean.TRUE, resp.getData().get("chatConfigured"));
        assertEquals(Boolean.FALSE, resp.getData().get("embeddingConfigured"));
    }

    private static void setKey(KnowledgeBaseController controller, String field, String value)
            throws Exception {
        Field f = KnowledgeBaseController.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(controller, value);
    }
}
