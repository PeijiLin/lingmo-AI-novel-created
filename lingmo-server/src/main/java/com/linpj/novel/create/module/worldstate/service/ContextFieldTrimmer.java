package com.linpj.novel.create.module.worldstate.service;

/**
 * 上下文长度预算硬控的共用实现（工作台 ContextAssemblyService 与整书快照共用同一裁剪序）：
 * 风格 → digest 截尾 → 历史伏笔 → 世界观硬上限（正典页块完整保留）→ 角色信息兜底。
 * 总量口径：五字段长度 + otherChars（只计量不裁剪的部分，如用户指令/待审稿）。
 */
public final class ContextFieldTrimmer {

    /** 字段总预算（字符；中文约 1 字 ≈ 1 token 折算） */
    public static final int BUDGET_CHARS = 8000;

    /** story_digest 截断保留尾部长度 */
    public static final int DIGEST_KEEP = 600;

    /** 世界观设定硬上限 */
    public static final int WORLD_HARD_CAP = BUDGET_CHARS * 2 / 5;

    /** 角色信息兜底保留最小长度 */
    public static final int CHARACTER_MIN_KEEP = 200;

    private ContextFieldTrimmer() {
    }

    /** 预算字段快照：五类可裁字段 + 只计量字符数（otherChars） */
    public record Fields(String worldSetting, String characterInfo, String storyDigest,
                         String activePlotThreads, String style, int otherChars) {

        /** 当前总量（字段长度 + 只计量部分） */
        public int total() {
            return len(worldSetting) + len(characterInfo) + len(storyDigest) + len(activePlotThreads)
                    + len(style) + otherChars;
        }
    }

    /** 按共用裁剪序压回预算（未超限原样返回；出场角色卡仅极端兜底时保头硬截） */
    public static Fields trim(Fields fields) {
        String world = fields.worldSetting();
        String characters = fields.characterInfo();
        String digest = fields.storyDigest();
        String threads = fields.activePlotThreads();
        String style = fields.style();
        int other = fields.otherChars();
        if (total(world, characters, digest, threads, style, other) <= BUDGET_CHARS) {
            return fields;
        }
        style = null;
        if (total(world, characters, digest, threads, style, other) <= BUDGET_CHARS) {
            return new Fields(world, characters, digest, threads, style, other);
        }
        digest = truncateDigest(digest);
        if (total(world, characters, digest, threads, style, other) <= BUDGET_CHARS) {
            return new Fields(world, characters, digest, threads, style, other);
        }
        threads = null;
        world = wikiAwareHardCap(world);
        characters = characterHardCap(characters,
                total(world, characters, digest, threads, style, other) - BUDGET_CHARS);
        return new Fields(world, characters, digest, threads, style, other);
    }

    /** 五字段 + 只计量部分的长度求和 */
    private static int total(String world, String characters, String digest, String threads, String style, int other) {
        return len(world) + len(characters) + len(digest) + len(threads) + len(style) + other;
    }

    /**
     * 带正典块感知的硬截断：worldSetting = [wiki 页块]\n[原始设定]。
     * 页块完整保留（超长时单独截其 canonical 描述已在 renderPages 内完成）；
     * 原始设定压到剩余额度，额度耗尽也保留头部标记。
     */
    public static String wikiAwareHardCap(String worldSetting) {
        if (worldSetting == null || worldSetting.length() <= WORLD_HARD_CAP) {
            return worldSetting;
        }
        int split = worldSetting.indexOf("\n");
        boolean wikiFirst = worldSetting.startsWith("【正典设定页") && split > 0;
        if (!wikiFirst) {
            return hardCapStatic(worldSetting, WORLD_HARD_CAP);
        }
        String wikiBlock = worldSetting.substring(0, split);
        String original = worldSetting.substring(split + 1);
        int remaining = Math.max(WORLD_HARD_CAP - wikiBlock.length(), 0);
        if (original.length() <= remaining) {
            return worldSetting;
        }
        if (remaining == 0) {
            return wikiBlock; // 极端：页块本身吃满预算，原始设定整体丢弃
        }
        return wikiBlock + "\n……" + original.substring(original.length() - remaining);
    }

    /** 静态硬截断（保头部 + 截断标记；null/未超限原样返回） */
    private static String hardCapStatic(String text, int cap) {
        if (text == null || text.length() <= cap || cap <= 0) {
            return text;
        }
        String marker = "\n……(设定过长已截断，完整版见书籍设定)";
        return text.substring(0, Math.max(0, cap - marker.length())) + marker;
    }

    /** story_digest 截断（保留最近尾部；已短于保留长度时不变） */
    private static String truncateDigest(String digest) {
        if (digest == null || digest.length() <= DIGEST_KEEP) {
            return digest;
        }
        return "……" + digest.substring(digest.length() - DIGEST_KEEP);
    }

    /** 角色信息兜底截断（保头部：角色列表与出场状态在头部，头部是最重要信息） */
    private static String characterHardCap(String characterInfo, int overflow) {
        if (overflow <= 0) {
            return characterInfo;
        }
        int currentLen = len(characterInfo);
        return hardCap(characterInfo, Math.max(currentLen - overflow, CHARACTER_MIN_KEEP));
    }

    /** 硬截断（保头部 + 截断标记；null/未超限原样返回） */
    private static String hardCap(String text, int cap) {
        if (text == null || text.length() <= cap || cap <= 0) {
            return text;
        }
        String marker = "\n……(设定过长已截断，完整版见书籍设定)";
        return text.substring(0, Math.max(0, cap - marker.length())) + marker;
    }

    /** null 安全长度 */
    private static int len(String s) {
        return s == null ? 0 : s.length();
    }
}
