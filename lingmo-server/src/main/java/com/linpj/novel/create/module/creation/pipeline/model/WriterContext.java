package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;

/**
 * Writer 上下文（由 ContextAssemblyService 统一组装；阶段1 先由编排器用请求直填，
 * 阶段2 起从 World State 账本组装：world_setting + story_digest + 出场角色卡 + 伏笔 + 大纲）
 *
 * @author HL
 */
@Data
public class WriterContext implements Serializable {

    /** 书籍ID */
    private Long bookId;

    /** 章节ID */
    private Long chapterId;

    /** 用户输入（续写指令/草稿/关键词） */
    private String userInput;

    /** 创作类型：续写 / 对话 / 情节 / 描写 / 润色 / 灵感 */
    private String creationType;

    /** 标题 */
    private String title;

    /** 世界观设定（阶段2起：服务端 book_info.world_setting 为唯一事实源，前端值仅覆盖提示） */
    private String worldSetting;

    /** 风格要求 */
    private String style;

    /** 作者判断（章节 HITL）：本次修订的作者决定；不混入 userInput，仅本次运行生效 */
    private String authorDirective;

    /** 出场角色卡（完整）+ 当前动态状态（阶段2起由账本组装） */
    private String characterInfo;

    /** 滚动前情摘要（<=2000 字，阶段2起） */
    private String storyDigest;

    /** 活跃伏笔清单（阶段2起） */
    private String activePlotThreads;

    /** 章节大纲（REFINED/PRECISE；可空=Planner 降级直写） */
    private ChapterOutline outline;

    /**
     * RAG 召回数上限（M5-F1：L1 预算档召回减半的传递通道；null = 默认召回数）。
     * 由编排器在预算预警时注入，装配器不感知预算。
     */
    private Integer ragTopLimit;

    /** A non-null value selects the candidate path, even when frozen retrieval found no evidence. */
    private String frozenEvidence;

    /** 本次运行的模型引用（组装时由 PipelineRequest 盖章）；null = 平台默认 */
    private ModelRef modelRef;

    /** 最近一次装配清单（上下文装配器模式由 WriterAgent 回填，供 pipeline 落 CONTEXT 产物；不参与序列化） */
    private transient com.linpj.novel.create.module.creation.agent.context.PromptManifest promptManifest;
}
