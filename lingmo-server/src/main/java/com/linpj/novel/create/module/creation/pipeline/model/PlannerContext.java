package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;

/**
 * Planner 上下文（由 ContextAssemblyService 统一组装）
 *
 * @author HL
 */
@Data
public class PlannerContext implements Serializable {

    /** 书籍ID */
    private Long bookId;

    /** 章节ID */
    private Long chapterId;

    /** 用户输入 */
    private String userInput;

    /** 标题 */
    private String title;

    /** 世界设置 */
    private String worldSetting;

    /** 出场候选角色卡（含角色 ID，供大纲 characterIds 引用） */
    private String characterInfo;

    /** 滚动前情摘要 */
    private String storyDigest;

    /** 活跃伏笔清单（含伏笔 ID，供 plotOps 引用） */
    private String activePlotThreads;

    /** 创作类型 */
    private String creationType;

    /** 风格要求 */
    private String style;

    /** 作者本次创作指令（HITL，可空；非空时注入提示词） */
    private String authorDirective;

    /** 本次运行的模型引用（组装时由 PipelineRequest 盖章）；null = 平台默认 */
    private ModelRef modelRef;

    /** 最近一次装配清单（装配器模式由 PlannerAgent 回填；不参与序列化） */
    private transient com.linpj.novel.create.module.creation.agent.context.PromptManifest promptManifest;
}
