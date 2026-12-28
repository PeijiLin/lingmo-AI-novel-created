package com.linpj.novel.create.common.utils;

import java.util.Locale;
import java.util.Set;

/**
 * AI Key 配置探测（QA #10：入库失败不能把后端配置文件暴露给普通用户）。
 *
 * <p>只判断「是否已配置」：仓库默认值与常见占位符一律视为未配置；
 * 输出永远是布尔，绝不回显 key 或配置文件名。
 *
 * @author HL
 */
public final class AiKeyProbe {

    /** application.yml 的默认占位与常见示例值（小写比较） */
    private static final Set<String> PLACEHOLDERS = Set.of(
            "sk-xxxx", "sk-xxx", "sk-xxxxx", "sk-your-api-key",
            "your-api-key", "changeme", "change-me", "placeholder", "test");

    private AiKeyProbe() {
    }

    /** 判断是否Configured */
    public static boolean isConfigured(String apiKey) {
        if (apiKey == null) {
            return false;
        }
        String key = apiKey.trim();
        if (key.isEmpty()) {
            return false;
        }
        return !PLACEHOLDERS.contains(key.toLowerCase(Locale.ROOT));
    }
}
