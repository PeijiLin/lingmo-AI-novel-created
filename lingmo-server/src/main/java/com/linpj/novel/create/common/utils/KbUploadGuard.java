package com.linpj.novel.create.common.utils;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * 知识库素材上传守卫（DEF-10，2026-12-15 测试修复）。
 *
 * <p>此前上传仅靠 Tika 能否解析兜底：evil.html / test.txt.exe / 伪 exe 均可入库。
 * 三重校验：① 最终扩展名白名单（txt/md/pdf/doc/docx）；② 文件名中段危险扩展拒绝
 * （双扩展名 test.txt.exe、a.html.txt）；③ 内容侧魔数/嗅探（pdf=%PDF、docx=PK、doc=D0CF11E0、
 * txt/md 含 NUL 视为二进制拒绝、HTML 文档改名为 txt 也拒绝——防未来原文预览的存储 XSS 面）。
 */
public final class KbUploadGuard {

    /** ALLOWEDEXTENSIONS集合 */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("txt", "md", "pdf", "doc", "docx");

    /** 文件名任一点分段命中即拒绝（含双扩展名中间段与最终段） */
    private static final Set<String> DANGEROUS_SEGMENTS = Set.of(
            "html", "htm", "svg", "js", "mjs", "exe", "bat", "cmd", "sh", "ps1",
            "dll", "msi", "jar", "php", "jsp", "asp", "aspx");

    private KbUploadGuard() {
    }

    /**
     * 上传入参三重校验；不合法抛 PARAMS_ERROR。
     *
     * @param fileName 原始文件名（已过 safeFileName，但保留扩展信息）
     * @param head     文件头字节（前 8KB 足够判定魔数与文本嗅探）
     */
    public static void requireAcceptable(String fileName, byte[] head) {
        String name = fileName == null ? "" : fileName.trim().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的素材类型（仅支持 txt/md/pdf/doc/docx）");
        }
        // ① 任一点分段（含最终扩展）危险即拒；② 最终扩展必须在白名单
        for (String segment : name.split("\\.")) {
            if (DANGEROUS_SEGMENTS.contains(segment)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "文件名包含不受支持的扩展名");
            }
        }
        String extension = name.substring(dot + 1);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的素材类型（仅支持 txt/md/pdf/doc/docx）");
        }
        // ③ 内容侧校验
        byte[] safeHead = head == null ? new byte[0] : head;
        switch (extension) {
            case "pdf" -> requireMagic(safeHead, new byte[]{'%', 'P', 'D', 'F'});
            case "docx" -> requireMagic(safeHead, new byte[]{'P', 'K'});
            case "doc" -> requireMagic(safeHead, new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0});
            default -> requireTextLike(safeHead);
        }
    }

    /** 确保Magic */
    private static void requireMagic(byte[] head, byte[] magic) {
        if (head.length < magic.length) {
            throw mismatch();
        }
        for (int i = 0; i < magic.length; i++) {
            if (head[i] != magic[i]) {
                throw mismatch();
            }
        }
    }

    /** txt/md：NUL 二进制特征拒绝；整份内容是 HTML 文档的也拒绝（改名 html） */
    private static void requireTextLike(byte[] head) {
        for (byte b : head) {
            if (b == 0) {
                throw mismatch();
            }
        }
        String text = new String(head, 0, Math.min(head.length, 512), StandardCharsets.UTF_8).stripLeading();
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.startsWith("<!doctype html") || lower.startsWith("<html")) {
            throw mismatch();
        }
    }

    /** 不一致 */
    private static BusinessException mismatch() {
        return new BusinessException(ErrorCode.PARAMS_ERROR, "文件内容与扩展名不符或无法解析");
    }
}
