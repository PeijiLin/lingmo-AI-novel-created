package com.linpj.novel.create.module.creation.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtractionAgentPromptTest {
    @Test
    void continuityPromptRequiresEvidenceBeforeUnknown() {
        String prompt = ExtractionAgent.CONTINUITY_SYSTEM_PROMPT;
        assertTrue(prompt.contains("只有在正文确实没有可核验信息时才使用 UNKNOWN"));
        assertTrue(prompt.contains("有原文证据时必须给出 PASS 或 CONFLICT"));
    }
}
