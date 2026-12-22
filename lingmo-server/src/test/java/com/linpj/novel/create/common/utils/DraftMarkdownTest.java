package com.linpj.novel.create.common.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 正文最小格式解析：与前端 utils/tiptap.ts 共用 shared/format-cases.json，
 * 任一侧规则漂移都会让样例失败（防分叉门禁）。
 */
class DraftMarkdownTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void sharedFormatCasesMatchFrontend() throws Exception {
        JsonNode cases = JSON.readTree(
                Files.readString(Path.of("..", "shared", "format-cases.json"), StandardCharsets.UTF_8));
        for (JsonNode item : cases) {
            String name = item.get("name").asText();
            String input = item.get("input").asText();
            JsonNode actual = JSON.readTree(JsonUtil.toJson(DraftMarkdown.document(input)));
            assertEquals(item.get("doc"), actual, name);
            if (item.hasNonNull("plain")) {
                assertEquals(item.get("plain").asText(), DraftTextSanitizer.clean(input), name + " · 纯文本出口");
            }
        }
    }

    @Test
    void adoptionDocumentIsStructuredNotLineParagraphs() throws Exception {
        JsonNode doc = JSON.readTree(JsonUtil.toJson(
                DraftMarkdown.document("## 风声\n他说**别回头**。\n> 引一句\n---\n收束。")));
        assertEquals("heading", doc.get("content").get(0).get("type").asText());
        assertEquals(2, doc.get("content").get(0).get("attrs").get("level").asInt());
        JsonNode paragraph = doc.get("content").get(1);
        assertEquals("bold", paragraph.get("content").get(1).get("marks").get(0).get("type").asText());
        assertEquals("blockquote", doc.get("content").get(2).get("type").asText());
        assertEquals("horizontalRule", doc.get("content").get(3).get("type").asText());
    }

    @Test
    void plainTextOutletNeverLeaksMarkers() {
        String plain = DraftTextSanitizer.clean("## 标题\n**粗**与*斜*\n> 引用\n---\n尾");
        assertEquals("标题\n粗与斜\n引用\n\n尾", plain);
    }
}
