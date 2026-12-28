package com.linpj.novel.create.module.creation.agent.tool;

/**
 * 工具访问策略（A3.1）：执行与回执复用的统一授权判断。
 *
 * 五重校验在 Registry 侧能独立完成的部分（角色、作品、快照作用域）在此实现；
 * 资源归属（pageId 属于本书）与快照有效性由工具/快照服务在各自边界内校验。
 * 未声明能力的旧工具保持开放语义，不影响既有单章路径。
 */
public final class ToolAccessPolicy {

    private ToolAccessPolicy() {
    }

    /** 决策记录类 */
    public record Decision(boolean allowed, String reason) {
        /** 允许 */
        public static Decision allow() {
            return new Decision(true, null);
        }

        /** deny */
        public static Decision deny(String reason) {
            return new Decision(false, reason);
        }
    }

    /**
     * @param tool    已注册工具
     * @param context 执行上下文（role/bookId/snapshotId 由网关注入）
     */
    public static Decision check(AgentTool tool, AgentTool.AgentContext context) {
        if (tool == null || context == null) {
            return Decision.deny("工具或上下文缺失");
        }
        AgentTool.ToolCapability capability = tool.capability();
        if (capability == null) {
            return Decision.allow();
        }
        if (!capability.roles().isEmpty()) {
            String role = context.role();
            if (role == null || !capability.roles().contains(role)) {
                return Decision.deny("当前角色无权调用工具 " + tool.name());
            }
        }
        if (capability.requiresBook() && context.bookId() == null) {
            return Decision.deny("缺少作品作用域（bookId 不可用）");
        }
        if (capability.requiresSnapshot() && context.snapshotId() == null) {
            return Decision.deny("缺少快照作用域（snapshotId 不可用）");
        }
        return Decision.allow();
    }
}
