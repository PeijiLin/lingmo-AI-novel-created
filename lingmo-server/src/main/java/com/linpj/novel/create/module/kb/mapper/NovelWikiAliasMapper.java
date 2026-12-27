package com.linpj.novel.create.module.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAlias;

/**
 * Wiki 别名 Mapper（novel_wiki_alias）
 *
 * @author HL
 */
public interface NovelWikiAliasMapper extends BaseMapper<NovelWikiAlias> {

    /** 原子幂等插入：同书同归一化别名已存在时跳过（ON CONFLICT DO NOTHING） */
    int insertIfAbsent(NovelWikiAlias alias);
}
