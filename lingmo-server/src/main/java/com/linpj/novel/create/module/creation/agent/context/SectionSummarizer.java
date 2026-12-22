package com.linpj.novel.create.module.creation.agent.context;

/**
 * 段落生成式压缩接缝（P3 机制预留）：仅在预算硬顶且开关开启时由装配器调用，
 * 实现方负责把超限段压缩到 maxTokens 估算以内。无实现注入时装配器回退截尾，禁止假装压缩。
 */
@FunctionalInterface
public interface SectionSummarizer {

    /** 把指定段文本压缩到 maxTokens 估算以内并返回 */
    String summarize(String sectionId, String text, int maxTokens);
}
