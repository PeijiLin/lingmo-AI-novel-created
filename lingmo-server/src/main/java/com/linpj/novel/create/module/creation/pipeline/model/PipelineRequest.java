package com.linpj.novel.create.module.creation.pipeline.model;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.worldstate.service.TaskContextSnapshot;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.io.Serializable;
import java.util.Map;

/**
 * 管道执行请求（由 AiChatRequest 派生，编排器唯一入参契约）
 *
 * @author HL
 */
@Data
public class PipelineRequest implements Serializable {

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

    /**
     * 世界观（前端传入仅作覆盖提示，服务端以 book_info.world_setting 为唯一事实源；
     * 书籍未配置 world_setting 时使用该值）
     */
    private String worldSetting;

    /** 样式 */
    private String style;

    /** 创作模式，默认 FAST */
    private CreationMode mode = CreationMode.FAST;

    /** 重写轮数上限，默认 2，硬上限 3 */
    private int maxRewriteRounds = 2;

    /** 机制开关请求级覆盖（null = 部署默认；仅已知键生效，见 PipelineFeatures.merged） */
    private Map<String, Boolean> features;

    /** 自主性等级请求级覆盖（R2b L4 定制档：PLANNER/WRITER/CRITIC → "L1"/"L2"；
     *  未知键/值忽略；优先级：覆盖 > 模式矩阵 > L1 兑底；null = 矩阵默认） */
    private Map<String, String> autonomyOverrides;

    /** 本章目标字数（可空：未配置时 RC-11 字数规则静默） */
    private Integer targetWordCount;

    /** 视角约束（如"第三人称限知"；可空：未配置时 RC-12 POV 规则静默） */
    private String pov;

    /**
     * 章节作者判断（HITL）：作者对本次修订的明确决定；不混入 userInput，
     * 由 Writer/重写提示词以「作者修订指令」身份注入，仅本次运行生效。
     */
    private String authorDirective;

    /** 章节预览：dryRun 语义（安全修复照做，但不写大纲/伏笔/提案/审计/人审） */
    private boolean preview;

    /**
     * 发起用户（仅服务端从登录态/任务消息盖章写入，{@link #from} 不从前端请求抄）；
     * 异步链路靠该字段 + modelRef 快照重建用户模型选择。
     */
    private Long userId;

    /** 本次运行的模型引用快照（入口盖章）；null = 平台默认模型路径 */
    private ModelRef modelRef;

    /**
     * 任务级上下文快照缓存（创作链路优化 #2：运行时旁路，不参与序列化/相等性比较）。
     * 同一 PipelineRequest 实例内 Writer/Critic/Planner 共享静态上下文装配结果；
     * transient 字段不随 Kafka / JSON 传递，任务结束随请求对象回收。
     */
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private transient volatile TaskContextSnapshot contextSnapshot;

    /** 由通用请求构建管道请求（mode/maxRewriteRounds 缺省走默认值） */
    public static PipelineRequest from(AiChatRequest request) {
        PipelineRequest pipelineRequest = new PipelineRequest();
        pipelineRequest.setBookId(request.getBookId());
        pipelineRequest.setChapterId(request.getChapterId());
        pipelineRequest.setUserInput(request.getUserInput());
        pipelineRequest.setCreationType(request.getCreationType());
        pipelineRequest.setTitle(request.getTitle());
        pipelineRequest.setWorldSetting(request.getWorldSetting());
        pipelineRequest.setStyle(request.getStyle());
        if (request.getMode() != null) {
            pipelineRequest.setMode(request.getMode());
        }
        if (request.getMaxRewriteRounds() != null) {
            // 硬上限 3：止损线不因入参放开
            pipelineRequest.setMaxRewriteRounds(Math.min(3, Math.max(1, request.getMaxRewriteRounds())));
        }
        pipelineRequest.setFeatures(request.getFeatures());
        pipelineRequest.setAutonomyOverrides(request.getAutonomyOverrides());
        pipelineRequest.setTargetWordCount(request.getTargetWordCount());
        pipelineRequest.setPov(request.getPov());
        pipelineRequest.setAuthorDirective(request.getAuthorDirective());
        pipelineRequest.setPreview(Boolean.TRUE.equals(request.getPreview()));
        return pipelineRequest;
    }
}
