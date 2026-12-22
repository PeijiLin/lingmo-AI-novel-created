package com.linpj.novel.create.module.worldstate.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.worldstate.entity.NovelCanonProposal;
import org.apache.ibatis.annotations.Mapper;

/**
 * 正典提案暂存账本 Mapper（自主性改造 R2a）
 *
 * @author HL
 */
@Mapper
public interface NovelCanonProposalMapper extends BaseMapper<NovelCanonProposal> {
}
