package com.linpj.novel.create.common.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * A2 导演回合配置：单回合围栏（步数/token/墙钟）与回合上限（每目标章/每任务）。
 *
 * <p>围栏是硬上限，不因恢复或换租约重置；A5 再接入跨恢复预算与无进展熔断。
 */
@Component
@ConfigurationProperties(prefix = "novel.book-creation.director")
public class BookDirectorProperties {

    /** 最大值轮次章节 */
    private int maxRoundsPerChapter = 8;

    /** 最大值轮次运行 */
    private int maxRoundsPerRun = 40;

    /** 最大值步骤 */
    private int maxSteps = 6;

    /** 令牌预算 */
    private long tokenBudget = 12_000;

    /** wall时钟毫秒 */
    private long wallClockMs = 120_000;

    /**
     * 单任务导演累计 token 上限；0 = 不设独立上限（沿用整书预算）。
     * 默认 480k ≈ 40 回合 × 12k 单回合围栏：回合上限之外再加一层预算兜底，
     * 避免长跑任务在模型异常循环中耗尽整书额度。
     */
    private long maxTokensPerRun = 480_000;

    public int getMaxRoundsPerChapter() {
        return maxRoundsPerChapter;
    }

    public void setMaxRoundsPerChapter(int maxRoundsPerChapter) {
        this.maxRoundsPerChapter = maxRoundsPerChapter;
    }

    public int getMaxRoundsPerRun() {
        return maxRoundsPerRun;
    }

    public void setMaxRoundsPerRun(int maxRoundsPerRun) {
        this.maxRoundsPerRun = maxRoundsPerRun;
    }

    public int getMaxSteps() {
        return maxSteps;
    }

    public void setMaxSteps(int maxSteps) {
        this.maxSteps = maxSteps;
    }

    public long getTokenBudget() {
        return tokenBudget;
    }

    public void setTokenBudget(long tokenBudget) {
        this.tokenBudget = tokenBudget;
    }

    public long getWallClockMs() {
        return wallClockMs;
    }

    public void setWallClockMs(long wallClockMs) {
        this.wallClockMs = wallClockMs;
    }

    public long getMaxTokensPerRun() {
        return maxTokensPerRun;
    }

    public void setMaxTokensPerRun(long maxTokensPerRun) {
        this.maxTokensPerRun = maxTokensPerRun;
    }
}
