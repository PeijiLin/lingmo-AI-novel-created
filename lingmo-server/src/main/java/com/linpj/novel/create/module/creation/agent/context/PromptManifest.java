package com.linpj.novel.create.module.creation.agent.context;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * 一次调用的装配审计清单：记录每段的指纹与计量，回答「这次调用收到了什么」。
 * cacheHitTokensEst 为 L0+L1 稳定前缀的 token 估算（可缓存前缀上界），非 provider 确认命中数。
 * 不含正文，正文仍在创作产物中归档。promptVersion 变更 = 缓存失效，发布时必须同步更新。
 */
public record PromptManifest(String agent, String promptVersion, String systemHash, int inputTokensEst,
                             int cacheHitTokensEst, List<SectionStat> sections) {

    /** 当前装配契约版本（文案/顺序/裁剪口径变更时必须升版） */
    public static final String VERSION = "v2-p1";

    /** 单段计量：hash/chars/tokens 为裁剪后有效文本口径；trimmed 时 trimKind=drop|tail */
    public record SectionStat(String id, String layer, String hash, int chars, int tokens,
                              boolean trimmed, String trimKind) {
    }

    /** 文本内容指纹（SHA-256 十六进制；算法不可用时退化 hashCode，仅弱化不失效） */
    public static String hashOf(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return Integer.toHexString((text == null ? "" : text).hashCode());
        }
    }
}
