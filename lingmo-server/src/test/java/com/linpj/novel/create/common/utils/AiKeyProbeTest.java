package com.linpj.novel.create.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AI Key 配置探测：占位符一律视为未配置 */
class AiKeyProbeTest {

    @Test
    void realKeysCountAsConfigured() {
        assertTrue(AiKeyProbe.isConfigured("sk-abc123real"));
        assertTrue(AiKeyProbe.isConfigured("  sk-abc123real  "));
    }

    @Test
    void placeholdersAndBlanksCountAsMissing() {
        assertFalse(AiKeyProbe.isConfigured(null));
        assertFalse(AiKeyProbe.isConfigured(""));
        assertFalse(AiKeyProbe.isConfigured("   "));
        assertFalse(AiKeyProbe.isConfigured("sk-xxxx"));
        assertFalse(AiKeyProbe.isConfigured("SK-XXXX"));
        assertFalse(AiKeyProbe.isConfigured("your-api-key"));
        assertFalse(AiKeyProbe.isConfigured("changeme"));
    }
}
