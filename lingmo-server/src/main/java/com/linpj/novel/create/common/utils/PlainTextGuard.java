package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;

/**
 * 纯文本字段守卫（DEF-15，2026-12-15 测试修复）。
 *
 * <p>昵称/笔名/章标题等展示字段此前依赖每个渲染点转义防 XSS（存储层不过滤、校验不一致，
 * 书名却早已拒绝 {@code <>}）。本守卫把书名口径推广到全部纯文本身份字段：
 * 统一在服务端拒绝 {@code <} 与 {@code >} 标记字符。富文本仅限正文的 Tiptap 结构化节点。
 */
public final class PlainTextGuard {

    private PlainTextGuard() {
    }

    /**
     * 校验纯文本字段不含 HTML 标记字符；含则抛 PARAMS_ERROR。
     *
     * @param value 字段值（null/空串视为合法——长度校验由调用方既有规则负责）
     * @param label 字段名（用于错误文案，如「章节标题」）
     */
    public static void requireNoMarkup(String value, String label) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (value.indexOf('<') >= 0 || value.indexOf('>') >= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, label + "不能包含 < > 符号");
        }
    }
}
