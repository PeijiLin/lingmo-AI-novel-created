package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * A3.2 遗留的工具面向：只读任务黑板聚合视图。
 *
 * <p>作品与任务身份来自执行上下文（bookId + bookRunId），模型参数只能选择视图边界，
 * 不能改写作品/任务身份。角色裁剪由 {@link BookBlackboardService} 按 role 执行。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BlackboardReadTool implements AgentTool {

    /** NAME */
    public static final String NAME = "blackboard_read";

    /** 黑板 */
    private final BookBlackboardService blackboard;

    public BlackboardReadTool(BookBlackboardService blackboard) {
        this.blackboard = blackboard;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "读取当前整书任务的黑板视图：各章状态、是否已采用、尝试次数、连续性、字数与候选摘要。"
                + "只读，不能修改任务或作品。";
    }

    @Override
    public String inputSchema() {
        return """
                {"type":"object","properties":{
                  "currentOrdinal":{"type":"integer","description":"可选：Writer/Critic 的当前章序边界；导演视图忽略"}
                }}""";
    }

    @Override
    public ToolCapability capability() {
        return ToolCapability.reader("DIRECTOR", "PLANNER", "WRITER", "CRITIC");
    }

    @Override
    public Object execute(AgentToolContext context, String argumentsJson) {
        AgentTool.AgentContext ctx = context.toAgentContext();
        Long bookId = ctx.bookId();
        if (bookId == null) {
            return "查询失败：本书上下文缺失（bookId 不可用）";
        }
        Long runId = asLong(ctx.get("bookRunId"));
        if (runId == null || runId <= 0) {
            return "查询失败：整书任务上下文缺失（bookRunId 不可用）";
        }
        Map<String, Object> args = parseArgs(argumentsJson);
        Integer currentOrdinal = asInteger(args.get("currentOrdinal"));
        BookBlackboardService.ViewerRole role = role(ctx.role());
        try {
            var board = blackboard.read(bookId, runId, role, currentOrdinal);
            return JsonUtil.toJson(board);
        } catch (BusinessException e) {
            return "查询失败：" + e.getMessage();
        }
    }

    /** 角色 */
    private static BookBlackboardService.ViewerRole role(String value) {
        try {
            return value == null ? BookBlackboardService.ViewerRole.DIRECTOR
                    : BookBlackboardService.ViewerRole.valueOf(value);
        } catch (IllegalArgumentException e) {
            return BookBlackboardService.ViewerRole.DIRECTOR;
        }
    }

    /** 长整数 */
    private static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** 整数 */
    private static Integer asInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** 解析参数 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseArgs(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return JsonUtil.fromJson(json, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }
}
