package com.linpj.novel.create.common.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * SSE 流配置（novel.pipeline.*）：content 合并窗口与静默心跳间隔。
 * 合并窗口/字符数 ≤0 表示关闭合并逐 chunk 直发；心跳间隔 ≤0 表示关闭心跳。
 */
@Component
@ConfigurationProperties(prefix = "novel.pipeline")
public class SseStreamingProperties {

    /** content 合并时间窗口（毫秒） */
    private long sseMergeMs = 50;

    /** content 合并字符阈值（合并文本达到即发） */
    private int sseMergeChars = 64;

    /** 静默心跳间隔（秒） */
    private long sseHeartbeatSeconds = 20;

    /** 合并窗口 Duration（负值钳为零=关闭合并的判定信号） */
    public Duration toMergeWindow() {
        return Duration.ofMillis(Math.max(0, sseMergeMs));
    }

    /** 合并时间窗口毫秒 */
    public long getSseMergeMs() {
        return sseMergeMs;
    }

    /** 设置合并时间窗口毫秒 */
    public void setSseMergeMs(long sseMergeMs) {
        this.sseMergeMs = sseMergeMs;
    }

    /** 合并字符阈值 */
    public int getSseMergeChars() {
        return sseMergeChars;
    }

    /** 设置合并字符阈值 */
    public void setSseMergeChars(int sseMergeChars) {
        this.sseMergeChars = sseMergeChars;
    }

    /** 心跳间隔秒 */
    public long getSseHeartbeatSeconds() {
        return sseHeartbeatSeconds;
    }

    /** 设置心跳间隔秒 */
    public void setSseHeartbeatSeconds(long sseHeartbeatSeconds) {
        this.sseHeartbeatSeconds = sseHeartbeatSeconds;
    }
}
