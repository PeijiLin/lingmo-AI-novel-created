package com.linpj.novel.create.module.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;

/**
 * Wiki 正典页 Mapper（novel_wiki_page）
 *
 * @author HL
 */
public interface NovelWikiPageMapper extends BaseMapper<NovelWikiPage> {

    /** 原子幂等插入：同书同类型同实体键已存在时返回 null（ON CONFLICT DO NOTHING） */
    Long insertIfAbsent(NovelWikiPage page);
}
