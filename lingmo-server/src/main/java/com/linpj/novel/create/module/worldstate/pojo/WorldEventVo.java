package com.linpj.novel.create.module.worldstate.pojo;

import lombok.Data;

import java.util.List;

/** 事件时间图只读投影（P2 切片 B）。 */
@Data
public class WorldEventVo {
    private Long id;
    private Integer chapterNum;
    private Integer sceneNo;
    private Integer dayIndex;
    private String timeKind;
    private String narrativeMode;
    private String eventDesc;
    private String location;
    private List<Long> participants;
    /** 参与者展示名（按角色卡映射；缺失时前端回退显示 ID） */
    private List<String> participantNames;
    private Long causedBy;
}
