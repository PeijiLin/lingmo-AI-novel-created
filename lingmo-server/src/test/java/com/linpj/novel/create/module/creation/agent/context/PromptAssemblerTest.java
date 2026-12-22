package com.linpj.novel.create.module.creation.agent.context;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 装配内核测试（P1 Task 1）：保序分流、token 估算、manifest 计量，
 * 预算裁剪仅 trimEnabled 时触发（OPTIONAL 低优先级先 drop、COMPRESSIBLE 截尾、REQUIRED 永不裁）。
 */
class PromptAssemblerTest {

    private static PromptSection section(String id, ContextLayer layer, PromptSection.Target target,
                                         PromptSection.Role role, int priority, String text) {
        return new PromptSection(id, layer, target, role, priority, text);
    }

    @Test
    void preservesInputOrderAndSplitsByTarget() {
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("book.world", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 50, "世界。\n\n"),
                section("contract.rules", ContextLayer.L0_CONTRACT, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, "规则。\n\n"),
                section("call.task", ContextLayer.L3_CALL, PromptSection.Target.USER, PromptSection.Role.REQUIRED, 100, "写第一章")));

        // 保序：声明顺序即最终顺序（重排是 P2 的显式变更，P1 不动）
        assertEquals("世界。\n\n规则。\n\n", assembled.system());
        assertEquals("写第一章", assembled.user());
        var manifest = assembled.manifest();
        assertEquals("writer", manifest.agent());
        assertEquals("v2-p1", manifest.promptVersion());
        assertEquals(PromptManifest.hashOf(assembled.system()), manifest.systemHash());
        assertEquals(3, manifest.sections().size());
        var world = manifest.sections().get(0);
        assertEquals("book.world", world.id());
        assertEquals("L1_BOOK", world.layer());
        assertEquals(5, world.chars());
        assertEquals(5, world.tokens()); // ceil(5 * 0.9) = 5
        assertEquals(PromptManifest.hashOf("世界。\n\n"), world.hash());
        assertFalse(world.trimmed());
    }

    @Test
    void tokenEstimatorBoundary() {
        assertEquals(0, TokenEstimator.estimateTokens(null));
        assertEquals(0, TokenEstimator.estimateTokens(""));
        assertEquals(1, TokenEstimator.estimateTokens("一"));
        assertEquals(9, TokenEstimator.estimateTokens("一二三四五六七八九十"));
    }

    @Test
    void unlimitedBudgetNeverTrims() {
        var budget = new PromptBudget(1, 1, 1, false);
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("book.world", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM,
                        PromptSection.Role.OPTIONAL, 1, "很长很长很长很长很长的世界观。")), budget);

        assertEquals("很长很长很长很长很长的世界观。", assembled.system());
        assertFalse(assembled.manifest().sections().get(0).trimmed(), "trimEnabled=false 时只计量不裁剪");
    }

    @Test
    void trimDropsOptionalByAscendingPriorityFirst() {
        String req = "必备段落内容必";      // 8 字 → 8 tok (ceil 7.2)
        String optLow = "低优先可选段落";   // 8 字 → 8 tok
        String optHigh = "高优先可选段落";  // 8 字 → 8 tok
        var budget = new PromptBudget(1000, 8, 1000, true);
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("req", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, req),
                section("opt.low", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.OPTIONAL, 1, optLow),
                section("opt.high", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.OPTIONAL, 9, optHigh)), budget);

        assertEquals(req, assembled.system(), "超配额先 drop 低优先级 OPTIONAL，REQUIRED 永不裁");
        var stats = assembled.manifest().sections();
        assertFalse(stats.get(0).trimmed());
        assertTrue(stats.get(1).trimmed());
        assertEquals("drop", stats.get(1).trimKind());
        assertEquals(0, stats.get(1).chars());
        assertTrue(stats.get(2).trimmed());
        assertEquals("drop", stats.get(2).trimKind());
    }

    @Test
    void trimTailsCompressibleKeepingTail() {
        String req = "必备段落内容必";                    // 7 字 → 7 tok
        String comp = "一二三四五六七八九十甲乙丙丁戊己";   // 16 字 → 15 tok
        var budget = new PromptBudget(1000, 16, 1000, true);
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("req", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, req),
                section("digest", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.COMPRESSIBLE, 10, comp)), budget);

        // 配额 16：req 占 7 tok，comp 只剩 9 tok → 保尾 10 字（ceil(10*0.9)=9）
        String kept = comp.substring(comp.length() - 10);
        assertEquals(req + kept, assembled.system());
        var stat = assembled.manifest().sections().get(1);
        assertTrue(stat.trimmed());
        assertEquals("tail", stat.trimKind());
        assertEquals(10, stat.chars());
    }

    @Test
    void configuredBudgetFromPropertiesTrims() {
        // 生产装配：properties 配额（L1 仅 8 tok）应触发裁剪（OPTIONAL 先丢）
        var props = new com.linpj.novel.create.common.config.properties.ContextBudgetProperties();
        props.setL1Max(8);
        var assembler = new PromptAssembler(props);
        var assembled = assembler.assemble("writer", List.of(
                section("req", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, "必备段落内容必"),
                section("opt", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.OPTIONAL, 1, "可选段落内容可选")));

        assertEquals("必备段落内容必", assembled.system());
        assertTrue(assembled.manifest().sections().get(1).trimmed());
    }

    @Test
    void summarizeEnabledUsesSummarizerForCompressibleOverCap() {
        var props = new com.linpj.novel.create.common.config.properties.ContextBudgetProperties();
        props.setL1Max(16);
        props.setSummarizeEnabled(true);
        SectionSummarizer summarizer = (id, text, maxTokens) -> "摘要[" + id + "]";
        var assembler = new PromptAssembler(props, summarizer);
        String comp = "一二三四五六七八九十甲乙丙丁戊己"; // 15 tok，超配额 16-7(req)=9
        var assembled = assembler.assemble("writer", List.of(
                section("req", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, "必备段落内容必"),
                section("digest", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.COMPRESSIBLE, 10, comp)));

        assertEquals("必备段落内容必摘要[digest]", assembled.system());
        var stat = assembled.manifest().sections().get(1);
        assertTrue(stat.trimmed());
        assertEquals("summarize", stat.trimKind());
    }

    @Test
    void summarizeEnabledWithoutSummarizerFallsBackToTail() {
        var budget = new PromptBudget(1000, 16, 1000, true, true);
        String comp = "一二三四五六七八九十甲乙丙丁戊己";
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("req", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, "必备段落内容必"),
                section("digest", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.COMPRESSIBLE, 10, comp)), budget);

        assertEquals("tail", assembled.manifest().sections().get(1).trimKind(),
                "无压缩器实现时回退截尾，禁止假装生成式压缩");
    }

    @Test
    void manifestCarriesCachePrefixEstimate() {
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("contract.rules", ContextLayer.L0_CONTRACT, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, "规则内容规则内容"), // 8字→8tok
                section("book.world", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 70, "世界观内容世界"), // 7字→7tok
                section("call.task", ContextLayer.L3_CALL, PromptSection.Target.USER, PromptSection.Role.REQUIRED, 100, "写第一章")));
        // 可缓存前缀估算 = L0+L1 段 token 合计（非 provider 确认命中）
        assertEquals(15, assembled.manifest().cacheHitTokensEst());
    }

    @Test
    void requiredSectionNeverTrimmedEvenOverBudget() {
        String req = "必备段落内容必备段落内容"; // 超配额也保留
        var budget = new PromptBudget(1000, 1, 1000, true);
        var assembled = new PromptAssembler().assemble("writer", List.of(
                section("req", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM, PromptSection.Role.REQUIRED, 100, req)), budget);

        assertEquals(req, assembled.system());
        assertFalse(assembled.manifest().sections().get(0).trimmed());
    }
}
