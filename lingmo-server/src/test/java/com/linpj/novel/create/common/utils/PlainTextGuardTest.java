package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 纯文本字段守卫（DEF-15）：昵称/笔名/章标题等展示字段统一拒绝 <> 标记字符，
 * 与书名既有策略一致（防护不再依赖每个渲染点都转义）。
 */
class PlainTextGuardTest {

    @Test
    void acceptsNormalText() {
        assertDoesNotThrow(() -> PlainTextGuard.requireNoMarkup("雾港信笺", "章节标题"));
        assertDoesNotThrow(() -> PlainTextGuard.requireNoMarkup("第一章 雨", "章节标题"));
        assertDoesNotThrow(() -> PlainTextGuard.requireNoMarkup(null, "章节标题"));
        assertDoesNotThrow(() -> PlainTextGuard.requireNoMarkup("", "章节标题"));
        // 引号、书名号等正常标点不拦
        assertDoesNotThrow(() -> PlainTextGuard.requireNoMarkup("「夜行」手记", "章节标题"));
    }

    @Test
    void rejectsMarkupCharacters() {
        assertThrows(BusinessException.class, () -> PlainTextGuard.requireNoMarkup("<b id=qx>QA", "昵称"));
        assertThrows(BusinessException.class, () -> PlainTextGuard.requireNoMarkup("笔名<b>", "笔名"));
        assertThrows(BusinessException.class, () -> PlainTextGuard.requireNoMarkup("第1章 <svg onload=alert(1)>", "章节标题"));
    }
}
