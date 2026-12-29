package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;

/**
 * Critic 上下文（由 ContextAssemblyService 统一组装）
 *
 * @author HL
 */
@Data
public class CriticContext implements Serializable {

    /** 书籍ID */
    private Long bookId;

    /** 待审正文 */
    private String draft;

    /** 标题 */
    private String title;

    /** 世界设置 */
    private String worldSetting;

    /** 出场角色卡与当前状态 */
    private String characterInfo;

    /** 滚动前情摘要 */
    private String storyDigest;

    /** 活跃伏笔清单 */
    private String activePlotThreads;

    /** 本章大纲（有则审查剧情是否符合大纲） */
    private ChapterOutline outline;

    /** 用户输入（辅助判定创作意图是否达成） */
    private String userInput;

    /** 创作类型 */
    private String creationType;

    /** 风格要求（审查 STYLE_DRIFT 的基准） */
    private String style;

    /** 作者本次创作指令（HITL，可空；非空时注入提示词） */
    private String authorDirective;

    /** 冻结证据 */
    private String frozenEvidence;

    /** 本次运行的模型引用（组装时由 PipelineRequest 盖章）；null = 平台默认 */
    private ModelRef modelRef;

    /** 最近一次装配清单（装配器模式由 CriticAgent 回填；不参与序列化） */
    private transient com.linpj.novel.create.module.creation.agent.context.PromptManifest promptManifest;
}
