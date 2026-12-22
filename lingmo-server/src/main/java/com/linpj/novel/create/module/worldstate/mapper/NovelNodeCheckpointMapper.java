package com.linpj.novel.create.module.worldstate.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.worldstate.entity.NovelNodeCheckpoint;
import org.apache.ibatis.annotations.Mapper;

/**
 * 节点 checkpoint Mapper（M5-F2 断点续跑账本）
 *
 * @author HL
 */
@Mapper
public interface NovelNodeCheckpointMapper extends BaseMapper<NovelNodeCheckpoint> {
}
