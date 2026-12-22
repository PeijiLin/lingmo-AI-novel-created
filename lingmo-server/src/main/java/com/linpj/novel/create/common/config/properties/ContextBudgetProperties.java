package com.linpj.novel.create.common.config.properties;

import com.linpj.novel.create.module.creation.agent.context.PromptBudget;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 上下文分层配额配置（novel.pipeline.context.*，token 估算口径）：装配器开启裁剪时生效。
 * 默认值取提案配额（L0 800 / L1 3500 / L2 3000）；L3 不设帽由任务决定。
 */
@Component
@ConfigurationProperties(prefix = "novel.pipeline.context")
public class ContextBudgetProperties {

    /** L0 契约层上限（token 估算） */
    private int l0Max = 800;

    /** L1 书级稳定层上限（token 估算） */
    private int l1Max = 3500;

    /** L2 章节层上限（token 估算） */
    private int l2Max = 3000;

    /** 生成式压缩总开关（默认关；开启且注入压缩实现时，超限 COMPRESSIBLE 段走压缩而非截尾） */
    private boolean summarizeEnabled = false;

    /** L0 配额 */
    public int getL0Max() {
        return l0Max;
    }

    /** 设置 L0 配额 */
    public void setL0Max(int l0Max) {
        this.l0Max = l0Max;
    }

    /** L1 配额 */
    public int getL1Max() {
        return l1Max;
    }

    /** 设置 L1 配额 */
    public void setL1Max(int l1Max) {
        this.l1Max = l1Max;
    }

    /** L2 配额 */
    public int getL2Max() {
        return l2Max;
    }

    /** 设置 L2 配额 */
    public void setL2Max(int l2Max) {
        this.l2Max = l2Max;
    }

    /** 生成式压缩是否启用 */
    public boolean isSummarizeEnabled() {
        return summarizeEnabled;
    }

    /** 设置生成式压缩开关 */
    public void setSummarizeEnabled(boolean summarizeEnabled) {
        this.summarizeEnabled = summarizeEnabled;
    }

    /** 转装配器预算（启用裁剪） */
    public PromptBudget toPromptBudget() {
        return new PromptBudget(l0Max, l1Max, l2Max, true, summarizeEnabled);
    }
}
