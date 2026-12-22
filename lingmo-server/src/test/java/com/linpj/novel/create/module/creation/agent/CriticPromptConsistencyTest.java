package com.linpj.novel.create.module.creation.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Critic 提示词契约（Task 10 基线 HIGH 用例根因）：正文内部自相矛盾必须在审查规则中
 * 显式命名为检查维度且定级 HIGH——真实基线首跑中模型未检出"死讯/活着"自相矛盾
 * 而以 7 分放行（golden-high-issue-001），根因是规则只列了对照设定基准的维度、
 * 未要求仅凭正文自身前后文判定内部矛盾。
 */
class CriticPromptConsistencyTest {

    @Test
    void reviewRulePromptNamesInternalContradictionAsHigh() {
        String prompt = CriticAgent.reviewRulePrompt();

        assertTrue(prompt.contains("INTERNAL_CONTRADICTION"), "规则必须命名内部矛盾维度");
        assertTrue(prompt.contains("正文内部自相矛盾"), "规则必须点明仅凭正文本身判定");
        assertTrue(prompt.contains("INTERNAL_CONTRADICTION 属于事实硬伤") || prompt.contains("一律 HIGH"),
                "内部矛盾必须定级 HIGH");
        assertTrue(prompt.contains("压至 7 以下"), "仅 MEDIUM/LOW 时不得把分数压至通过线以下（校准）");
        assertTrue(prompt.contains("不是事实不一致"), "文笔风格问题不得当作事实不一致扣分");
    }
}
