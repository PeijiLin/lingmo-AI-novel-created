package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 知识库素材上传守卫（DEF-10）：扩展名白名单 + 文件名危险段拒绝 + 内容魔数/嗅探三重校验。
 */
class KbUploadGuardTest {

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void acceptsWhitelistedTypes() {
        assertDoesNotThrow(() -> KbUploadGuard.requireAcceptable("笔记.txt", text("正文内容")));
        assertDoesNotThrow(() -> KbUploadGuard.requireAcceptable("设定.md", text("# 设定")));
        assertDoesNotThrow(() -> KbUploadGuard.requireAcceptable("书.pdf", text("%PDF-1.7 ...")));
        assertDoesNotThrow(() -> KbUploadGuard.requireAcceptable("书.docx", new byte[] {'P', 'K', 3, 4, 1, 2, 3}));
        assertDoesNotThrow(() -> KbUploadGuard.requireAcceptable("旧书.doc",
                new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 1, 2}));
        // 多点文件名：中间段非危险扩展可接受
        assertDoesNotThrow(() -> KbUploadGuard.requireAcceptable("my.notes.txt", text("内容")));
    }

    @Test
    void rejectsExecutableAndWebExtensions() {
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("evil.exe", new byte[] {1, 2, 3}));
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("evil.html", text("<script>alert(1)</script>")));
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("evil.svg", text("<svg/>")));
        // 双扩展名：中间段危险扩展一律拒绝
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("test.txt.exe", text("文本")));
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("a.html.txt", text("文本")));
    }

    @Test
    void rejectsContentExtensionMismatch() {
        // 声称 pdf/docx 但内容是文本 → 拒
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("假.pdf", text("这不是pdf")));
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("假.docx", text("这不是docx")));
        // txt 含 NUL（二进制特征）→ 拒
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("bin.txt", new byte[] {'a', 0, 'b'}));
        // txt 内容是 HTML 文档 → 拒（防改名 html 入库，未来原文预览存 XSS 面）
        assertThrows(BusinessException.class, () -> KbUploadGuard.requireAcceptable("页面.txt",
                text("<!DOCTYPE html><script>alert(1)</script>")));
    }
}
