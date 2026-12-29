package com.linpj.novel.create.common.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 全仓 LLM HTTP 超时配置（{@code novel.llm.http.*}）。
 *
 * <p>集中收敛建连超时与三条通道的读超时，避免各构建点散落魔法数字：
 * <ul>
 *   <li>{@code pipelineReadTimeout}：主创作流水线/L2 多步取证默认读超时（90s）；</li>
 *   <li>{@code bookLedgerReadTimeout}：整书账本与候选冻结审查读超时（120s，单次尝试）；</li>
 *   <li>{@code criticReadTimeout}：常规 Critic 审查/润色复核/成对比较独立通道读超时（60s）。</li>
 * </ul>
 */
@Component
@ConfigurationProperties(prefix = "novel.llm.http")
public class LlmHttpTimeoutProperties {

    /** 建连超时（共享 JDK HttpClient） */
    private Duration connectTimeout = Duration.ofSeconds(10);

    /** PIPELINE 通道读超时 */
    private Duration pipelineReadTimeout = Duration.ofSeconds(90);

    /** BOOK_LEDGER 通道读超时 */
    private Duration bookLedgerReadTimeout = Duration.ofSeconds(120);

    /** CRITIC 独立通道读超时 */
    private Duration criticReadTimeout = Duration.ofSeconds(60);

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getPipelineReadTimeout() {
        return pipelineReadTimeout;
    }

    public void setPipelineReadTimeout(Duration pipelineReadTimeout) {
        this.pipelineReadTimeout = pipelineReadTimeout;
    }

    public Duration getBookLedgerReadTimeout() {
        return bookLedgerReadTimeout;
    }

    public void setBookLedgerReadTimeout(Duration bookLedgerReadTimeout) {
        this.bookLedgerReadTimeout = bookLedgerReadTimeout;
    }

    public Duration getCriticReadTimeout() {
        return criticReadTimeout;
    }

    public void setCriticReadTimeout(Duration criticReadTimeout) {
        this.criticReadTimeout = criticReadTimeout;
    }
}
