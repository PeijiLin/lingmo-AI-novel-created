package com.linpj.novel.create.module.worldstate.pojo;

import lombok.Data;

import java.util.List;

/** 事件时间图只读投影（P2 切片 B）。 */
@Data
public class WorldEventVo {
    /** ID */
    private Long id;
    /** 章节数量 */
    private Integer chapterNum;
    /** scene无 */
    private Integer sceneNo;
    /** 天索引 */
    private Integer dayIndex;
    /** 时间类别 */
    private String timeKind;
    /** narrative模式 */
    private String narrativeMode;
    /** 事件Desc */
    private String eventDesc;
    /** 位置 */
    private String location;
    /** participants列表 */
    private List<Long> participants;
    /** 参与者展示名（按角色卡映射；缺失时前端回退显示 ID） */
    private List<String> participantNames;
    /** caused */
    private Long causedBy;
}
