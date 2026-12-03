package com.linpj.novel.create.pojo.pipeline;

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

    private Long taskId;

    private Long bookId;

    private Long chapterId;

    private String userInput;

    private String creationType;

    private String title;

    private String worldSetting;

    private String style;

    /** CreationMode 名称 */
    private String mode;

    private Integer maxRewriteRounds;

    /** 机制开关/自主性覆盖与字数、视角约束：崩溃恢复时必须原样带走，否则重启后行为漂移。 */
    private Map<String, Boolean> features;

    private Map<String, String> autonomyOverrides;

    private Integer targetWordCount;

    private String pov;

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
        // preview 是同步预览语义，异步消息刻意不携带；恢复时始终为 false。
        return message;
    }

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
        return request;
    }
}
