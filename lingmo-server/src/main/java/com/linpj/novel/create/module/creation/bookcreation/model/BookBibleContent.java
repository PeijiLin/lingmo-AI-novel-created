package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;

/**
 * 设定集内容（Story Bible）。
 *
 * <p>AI 生成草稿 → 作者编辑 → 确认 → 应用（同步到角色卡/关系边/正典页/世界观）。
 * characters 用 bibleKey 内部寻址（c1/c2…），关系边 toKey 指向同集人物；
 * settings 的 bibleKey（s1/s2…）在应用到正典页时作为幂等 entityKey。
 */
public record BookBibleContent(String synopsis, String worldSetting, String mainPlot, String endingDirection,
                               List<String> characterArcs, List<BibleCharacter> characters,
                               List<BibleSetting> settings) {

    /** 设定集角色记录类 */
    public record BibleCharacter(String bibleKey, String name, String role, String gender, Integer age,
                                 String occupation, String personality, String appearance, String background,
                                 String abilities, String weaknesses, String goals, String arc,
                                 List<BibleRelationship> relationships) {
    }

    /** 设定集Relationship记录类 */
    public record BibleRelationship(String toKey, String type, String description, Integer intensity) {
    }

    /** entityType: LOCATION / FACTION / ITEM / WORLD_RULE */
    public record BibleSetting(String bibleKey, String entityType, String title, String canonical,
                               List<String> aliases) {
    }
}
