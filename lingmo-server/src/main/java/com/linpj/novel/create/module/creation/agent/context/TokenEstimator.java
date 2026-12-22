package com.linpj.novel.create.module.creation.agent.context;

/** Token 估算工具：仅用于预算与 manifest 计量，不冒充真实计费（真实用量以网关回传为准）。 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    /** 估算文本 token 数：ceil(字符数 × 0.9)（中文约 1 字 ≈ 0.9 token，整数运算避免浮点边界误差） */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int len = text.length();
        return (len * 9 + 9) / 10;
    }
}
