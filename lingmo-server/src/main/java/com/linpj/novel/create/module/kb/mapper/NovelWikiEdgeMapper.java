package com.linpj.novel.create.module.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.kb.entity.NovelWikiEdge;

/**
 * Wiki 关系边 Mapper（无自定义 SQL；唯一约束见 sql/wiki_graph.sql）
 */
public interface NovelWikiEdgeMapper extends BaseMapper<NovelWikiEdge> {
}
