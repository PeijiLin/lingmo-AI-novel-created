package com.linpj.novel.create.module.creation.agent.context;

/**
 * 分层上下文预算（token 估算口径）：L0/L1/L2 各设上限，L3 不设帽（任务决定、必须完整）。
 * trimEnabled=false 时只计量不裁剪（P1 逐字 parity 路径）。
 */
public record PromptBudget(int l0Max, int l1Max, int l2Max, boolean trimEnabled, boolean summarizeEnabled) {

    /** 不限量：各层上限为最大值且不裁剪（P1 装配路径使用） */
    public static final PromptBudget UNLIMITED = new PromptBudget(Integer.MAX_VALUE, Integer.MAX_VALUE,
            Integer.MAX_VALUE, false, false);

    /** 兼容构造：不启用生成式压缩段 */
    public PromptBudget(int l0Max, int l1Max, int l2Max, boolean trimEnabled) {
        this(l0Max, l1Max, l2Max, trimEnabled, false);
    }

    /** 某层配额上限（L3 不设帽，返回最大值） */
    public int capFor(ContextLayer layer) {
        return switch (layer) {
            case L0_CONTRACT -> l0Max;
            case L1_BOOK -> l1Max;
            case L2_CHAPTER -> l2Max;
            case L3_CALL -> Integer.MAX_VALUE;
        };
    }
}
