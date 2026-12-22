package com.linpj.novel.create.module.kb.wiki;

import java.util.Map;

/**
 * Wiki 图谱只读视图：正典页节点 + Wiki 边与角色关系边合并
 */
public interface WikiGraphService {

    /** @param chapter 关系生效章号，null = 本书最大章号（当前态） */
    Map<String, Object> graph(Long bookId, Integer chapter, boolean includeDraft);
}
