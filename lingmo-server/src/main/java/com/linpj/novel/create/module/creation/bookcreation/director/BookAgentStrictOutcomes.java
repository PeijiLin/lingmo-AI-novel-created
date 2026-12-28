package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.module.creation.agent.runtime.AgentResult;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelUsage;

/**
 * A3.4 整书路径的严格结果映射（设计 4.4：新整书执行采用严格持久化/回退策略）。
 *
 * 旧单章网关把 WaitingHuman/契约失败/Degraded 转为 null 交安全网回退 L1——
 * 该容错语义在单章路径保留；整书路径（BookModelUsage 上下文存在时）不允许：
 * - WaitingHuman → 整书人审卡点（后续 A4 的持久作者请求；当前先以失败语义停住，不被吞）
 * - Degraded / 交付缺失 / 未知终态 → 契约失败（RESPONSE，不自动回 L1 烧同材料）
 * - FallbackL1（预算型降级）→ 保持（这是预算策略而非故障吞并）
 *
 * 人工问题仍先落 pendingAssertion（网关侧已有），此处保证调用链看得见“未完成”。
 */
public final class BookAgentStrictOutcomes {
    private BookAgentStrictOutcomes() {
    }

    /** 整书严格模式下的终态分类 */
    public enum Outcome { DELIVERED, BUDGET_FALLBACK, NEEDS_AUTHOR, CONTRACT_FAILED }

    /** Strict结果记录类 */
    public record StrictOutcome(Outcome outcome, AgentResult source, String reason) {
        /** delivered */
        public static StrictOutcome delivered(AgentResult source) {
            return new StrictOutcome(Outcome.DELIVERED, source, null);
        }

        /** 预算兜底 */
        public static StrictOutcome budgetFallback(AgentResult source, String reason) {
            return new StrictOutcome(Outcome.BUDGET_FALLBACK, source, reason);
        }
    }

    /** 交付校验失败/契约失败时抛出的严格模式异常（整书路径外不使用） */
    public static final class StrictContractException extends RuntimeException {
        public StrictContractException(String message) {
            super(message);
        }
    }

    /**
     * 人工卡点异常：严格模式下不回退 L1，由整书执行器持久化为作者请求。
     *
     * <p>A4 携带稳定请求 ID 与来源节点/步骤；旧构造器保持兼容。
     */
    public static final class WaitingAuthorException extends RuntimeException {
        /** question */
        private final String question;
        /** 请求ID */
        private final String requestId;
        /** 来源角色 */
        private final String originRole;
        /** 节点ID */
        private final String nodeId;
        /** 步骤无 */
        private final int stepNo;

        public WaitingAuthorException(String question) {
            this(question, null, null, null, 0);
        }

        public WaitingAuthorException(String question, String requestId, String originRole, String nodeId,
                                       int stepNo) {
            super("整书章内执行等待作者答复：" + (question == null ? "" : question));
            this.question = question == null ? "" : question;
            this.requestId = requestId;
            this.originRole = originRole;
            this.nodeId = nodeId;
            this.stepNo = stepNo;
        }

        public String question() {
            return question;
        }

        public String requestId() {
            return requestId;
        }

        public String originRole() {
            return originRole;
        }

        public String nodeId() {
            return nodeId;
        }

        public int stepNo() {
            return stepNo;
        }
    }

    /**
     * 将 L2 终态映射为整书严格结局。
     *
     * @param delivered L2 是否产出有效交付（Success 且正文非空由调用方判定后传入）
     */
    public static StrictOutcome map(AgentResult result, boolean delivered, String deliveredMissingReason) {
        if (result instanceof AgentResult.Success) {
            if (delivered) {
                return StrictOutcome.delivered(result);
            }
            throw new StrictContractException(deliveredMissingReason == null ? "L2 交付契约缺失" : deliveredMissingReason);
        }
        if (result instanceof AgentResult.FallbackL1 fallback) {
            return StrictOutcome.budgetFallback(result, fallback.reason());
        }
        if (result instanceof AgentResult.WaitingHuman waiting) {
            throw new WaitingAuthorException(waiting.question(), waiting.requestId(), waiting.originRole(),
                    waiting.nodeId(), waiting.stepNo());
        }
        if (result instanceof AgentResult.Degraded degraded) {
            throw new StrictContractException(degraded.reason() == null ? "L2 契约型失败" : degraded.reason());
        }
        throw new StrictContractException("L2 未知终态");
    }
}
