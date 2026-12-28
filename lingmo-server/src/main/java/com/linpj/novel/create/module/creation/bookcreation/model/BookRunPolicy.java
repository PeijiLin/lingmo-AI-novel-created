package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;

/** 书籍运行策略类 */
public record BookRunPolicy(BookExecutionMode executionMode, CreationMode mode, Map<ChapterRole, RolePolicy> roles) {
    public BookRunPolicy {
        Objects.requireNonNull(executionMode, "executionMode");
        roles = Map.copyOf(roles);
        if (!roles.keySet().equals(ChapterRole.forMode(mode))) {
            throw new IllegalArgumentException("执行策略与质量档的参与角色不匹配");
        }
        roles.forEach((role, policy) -> {
            Level requested = executionMode == BookExecutionMode.AUTONOMOUS && role != ChapterRole.POLISHER
                    ? Level.L2 : Level.L1;
            if (policy.requestedLevel() != requested) {
                throw new IllegalArgumentException("角色期望等级与整书执行模式不匹配");
            }
        });
    }

    /** 章节角色枚举 */
    public enum ChapterRole {
        PLANNER, WRITER, CRITIC, POLISHER;

        /** 模式 */
        public static Set<ChapterRole> forMode(CreationMode mode) {
            return switch (mode) {
                case FAST -> Set.of(WRITER);
                case STANDARD -> Set.of(WRITER, CRITIC);
                case REFINED, PRECISE -> Set.of(PLANNER, WRITER, CRITIC, POLISHER);
            };
        }
    }

    /** 等级枚举 */
    public enum Level { L1, L2 }

    /** 兜底原因枚举 */
    public enum FallbackReason { ADAPTER_NOT_READY, HISTORICAL_POLICY_MISSING }

    /** 角色策略类 */
    public record RolePolicy(Level requestedLevel, Level actualLevel, FallbackReason fallbackReason, int maxSteps,
                             long tokenBudget) {
        public RolePolicy {
            Objects.requireNonNull(requestedLevel, "requestedLevel");
            Objects.requireNonNull(actualLevel, "actualLevel");
            if (actualLevel == Level.L2) {
                if (requestedLevel != Level.L2 || fallbackReason != null || maxSteps <= 0 || tokenBudget <= 0) {
                    throw new IllegalArgumentException("L2 执行策略或围栏无效");
                }
            } else if (maxSteps != 0 || tokenBudget != 0 || (requestedLevel == Level.L2) != (fallbackReason != null)) {
                throw new IllegalArgumentException("L1 执行策略或降级原因无效");
            }
        }
    }
}
