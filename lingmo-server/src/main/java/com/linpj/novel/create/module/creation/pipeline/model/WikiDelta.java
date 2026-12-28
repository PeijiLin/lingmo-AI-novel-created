package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 定稿策展产物：叙事事实 + 关系边（LLM 结构化输出契约）
 * 只接受正文中真实出现的实体与引文；动态状态不入 attrs（权威仍在 state_fact）。
 */
@Data
public class WikiDelta implements Serializable {

    /** 事实列表 */
    private List<Fact> facts = new ArrayList<>();
    /** relations列表 */
    private List<Relation> relations = new ArrayList<>();

    /** 事实类 */
    @Data
    public static class Fact implements Serializable {
        /** CHARACTER / LOCATION / FACTION / ITEM / WORLD_RULE */
        private String entityType;
        /** 实体名（须在正文出现，或由引文定位） */
        private String name;
        /** 追加到 canonical 的叙事事实（≤120 字） */
        private String canonicalAppend;
        /** 正文原文引文（必须能在正文中命中，否则丢弃） */
        private String quote;
        /** 0-1，缺省 0.8 */
        private Double confidence;
        /** 别名列表 */
        private List<String> aliases = new ArrayList<>();
    }

    /** Relation类 */
    @Data
    public static class Relation implements Serializable {
        /** from */
        private String from;
        /** to */
        private String to;
        /** MENTOR / FAMILY / ALLY / ENEMY / SUBORDINATE / ROMANCE / OTHER */
        private String relationType;
        /** 描述 */
        private String description;
        /** 置信度 */
        private Double confidence;
    }
}
