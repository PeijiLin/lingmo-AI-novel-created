package com.linpj.novel.create.module.creation.pipeline.model;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * 异步创作任务消息（novel.creation.task topic 载荷）
 *
 * 携带完整管道参数：消费者崩溃重启后可从任务表 + 该消息重建管道入参。
 *
 * @author HL
 */
@Data
public class AsyncCreationTaskMessage implements Serializable {

    /** 任务ID */
    private Long taskId;

    /** 书籍ID */
    private Long bookId;

    /** 章节ID */
    private Long chapterId;

    /** 用户输入 */
    private String userInput;

    /** 创建类型 */
    private String creationType;

    /** 标题 */
    private String title;

    /** 世界设置 */
    private String worldSetting;

    /** 样式 */
    private String style;

    /** CreationMode 名称 */
    private String mode;

    /** 最大值重写轮次 */
    private Integer maxRewriteRounds;

    /** 机制开关/自主性覆盖与字数、视角约束：崩溃恢复时必须原样带走，否则重启后行为漂移。 */
    private Map<String, Boolean> features;

    /** 自治Overrides映射 */
    private Map<String, String> autonomyOverrides;

    /** 目标单词数量 */
    private Integer targetWordCount;

    /** pov */
    private String pov;

    /** 章节作者判断（HITL）：崩溃重建管道时必须原样携带，否则作者决定丢失 */
    private String authorDirective;

    /** 发起用户（服务端盖章）：异步消费者据此重建用户模型快照；不携带任何 Key 明文。 */
    private Long userId;

    /** 提交时的用户模型配置快照（只存 ID/版本/模型名）；configId 为空 = 平台默认 */
    private Long modelConfigId;

    /** 模型配置版本 */
    private Integer modelConfigVersion;

    /** 模型名称 */
    private String modelName;

    /**
     * 平台引用显式定版标记：true 表示提交时已决定走平台默认模型，消费端不得按当时配置重拍
     * （迟到任务改用用户 Key 计费是错误语义）。旧消息无此字段（null）时走重拍兼容路径。
     */
    private Boolean modelPlatform;

    /** of */
    public static AsyncCreationTaskMessage of(Long taskId, PipelineRequest request) {
        AsyncCreationTaskMessage message = new AsyncCreationTaskMessage();
        message.setTaskId(taskId);
        message.setBookId(request.getBookId());
        message.setChapterId(request.getChapterId());
        message.setUserInput(request.getUserInput());
        message.setCreationType(request.getCreationType());
        message.setTitle(request.getTitle());
        message.setWorldSetting(request.getWorldSetting());
        message.setStyle(request.getStyle());
        message.setMode(request.getMode().name());
        message.setMaxRewriteRounds(request.getMaxRewriteRounds());
        message.setFeatures(request.getFeatures());
        message.setAutonomyOverrides(request.getAutonomyOverrides());
        message.setTargetWordCount(request.getTargetWordCount());
        message.setPov(request.getPov());
        message.setAuthorDirective(request.getAuthorDirective());
        message.setUserId(request.getUserId());
        if (request.getModelRef() != null && request.getModelRef().isPlatform()) {
            message.setModelPlatform(Boolean.TRUE);
        } else if (request.getModelRef() != null) {
            message.setModelConfigId(request.getModelRef().configId());
            message.setModelConfigVersion(request.getModelRef().configVersion());
            message.setModelName(request.getModelRef().modelName());
        }
        // preview 是同步预览语义，异步消息刻意不携带；恢复时始终为 false。
        return message;
    }

    /** 转换为请求 */
    public PipelineRequest toRequest() {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(bookId);
        request.setChapterId(chapterId);
        request.setUserInput(userInput);
        request.setCreationType(creationType);
        request.setTitle(title);
        request.setWorldSetting(worldSetting);
        request.setStyle(style);
        request.setMode(CreationMode.valueOf(mode == null ? CreationMode.FAST.name() : mode));
        // 与 PipelineRequest.from 同一止损线：恢复的消息也受 1~3 硬边界约束。
        int rounds = maxRewriteRounds == null ? 2 : maxRewriteRounds;
        request.setMaxRewriteRounds(Math.min(3, Math.max(1, rounds)));
        request.setFeatures(features);
        request.setAutonomyOverrides(autonomyOverrides);
        request.setTargetWordCount(targetWordCount);
        request.setPov(pov);
        request.setAuthorDirective(authorDirective);
        request.setUserId(userId);
        if (Boolean.TRUE.equals(modelPlatform)) {
            request.setModelRef(ModelRef.platform(userId, request.getMode()));
        } else if (modelConfigId != null) {
            request.setModelRef(new ModelRef(userId, request.getMode(), modelConfigId,
                    modelConfigVersion, modelName));
        }
        return request;
    }
}
