package com.linpj.novel.create.module.worldstate.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.worldstate.entity.NovelCharacterState;
import com.linpj.novel.create.module.creation.pipeline.model.AliveStatus;

import java.util.List;
import java.util.Map;
import java.util.Set;
/**
 * 人物动态状态服务（角色卡是静态设定，本表是随剧情推进的当前态）
 *
 * 维护时机（设计 5.3）：章节定稿后由抽取节点增量更新（阶段3同步实现，阶段4挪入消费者）；
 * 读取时机：上下文组装时仅加载出场角色的当前状态。
 *
 * @author HL
 */
public interface CharacterStateService extends IService<NovelCharacterState> {

    /** 渲染指定角色的当前状态为 prompt 文本（characterIds 为空则渲染全部有状态的角色） */
    String renderStates(Long bookId, List<Long> characterIds);

    /**
     * 覆盖式更新某角色的当前状态（state 为自由结构：位置/心态/新获知信息/持有物品/受伤变化）
     */
    void updateState(Long bookId, Long characterId, Long chapterId, Object state);

    /**
     * 批量读取角色生死状态（B5 硬字段，RC-01 消费端）。
     * 容错语义：无状态记录 / 旧数据无字段 / 值非法 → UNKNOWN（宁可 UNKNOWN 不误判）。
     */
    Map<Long, AliveStatus> findAliveStatuses(Long bookId, List<Long> characterIds);

    /**
     * 批量读取角色持有物名清单（B5 硬字段，RC-06 消费端）。
     * 容错语义：无状态记录 / 旧数据无字段 → 空集。
     */
    Map<Long, Set<String>> findHeldItemNames(Long bookId, List<Long> characterIds);

    /** 位置事实（B1-1：RC-02 消费端——位置 + 状态快照所在章，移动事件校验的起点基准） */
    record LocationFact(String location, Long chapterId) {
    }

    /**
     * 批量读取角色当前位置与快照章（B1-1：位置为自由文本，规则侧自行归一化；
     * 容错语义：无状态记录 / 位置字段缺失 → location 为 null 的 LocationFact）。
     */
    Map<Long, LocationFact> findLocations(Long bookId, List<Long> characterIds);
}
