package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.agent.tool.ToolRegistry;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.ActiveCallRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.CanonRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.CurrentRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.DecisionRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.ProgressRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.SettlementRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.StageRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.ToolRow;
import com.linpj.novel.create.module.creation.pojo.BookRunActivityVo;
import com.linpj.novel.create.module.creation.pojo.BookRunActivityVo.ActiveModelCall;
import com.linpj.novel.create.module.creation.pojo.BookRunActivityVo.Current;
import com.linpj.novel.create.module.creation.pojo.BookRunActivityVo.Event;
import com.linpj.novel.create.module.creation.pojo.BookRunActivityVo.Progress;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 整书任务活动聚合（P0/P1）。
 *
 * <p>只读拼装现有账本：不改变任务状态，不新增表。当前阶段来自
 * creation_task.current_stage；过程事件来自阶段产物、模型调用、工具回执、
 * 导演决策、上下文快照与章节结算。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunActivityService {

    /** MAXLIMIT */
    private static final int MAX_LIMIT = 200;

    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 书籍运行Activity数据访问接口 */
    private final BookRunActivityMapper activity;

    public BookRunActivityService(BookCreationRunMapper runs, BookRunActivityMapper activity) {
        this.runs = runs;
        this.activity = activity;
    }

    /** 获取 */
    public BookRunActivityVo get(long bookId, long runId, int limit, Integer chapterOrdinal) {
        ThrowsUtils.throwIf(limit < 1 || limit > MAX_LIMIT, ErrorCode.PARAMS_ERROR, "活动条数必须在 1 到 200 之间");
        Run run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");

        ProgressRow counts = activity.progress(runId);
        Progress progress = counts == null ? new Progress(0, 0, 0, 0, 0)
                : new Progress(counts.adopted(), counts.ready(), counts.running(), counts.pending(), counts.total());

        CurrentRow currentRow = activity.current(runId);
        ActiveCallRow activeCall = activity.activeModelCall(runId);
        Current current = current(run, currentRow, activeCall);

        List<Event> events = new ArrayList<>();
        for (StageRow row : safe(activity.stageEvents(runId, limit))) {
            events.add(stageEvent(row));
        }
        for (ToolRow row : safe(activity.toolEvents(runId, limit))) {
            events.add(toolEvent(row));
        }
        for (DecisionRow row : safe(activity.decisionEvents(runId, limit))) {
            events.add(decisionEvent(row));
        }
        for (SettlementRow row : safe(activity.settlementEvents(bookId, run.startOrdinal(), run.endOrdinal(), limit))) {
            events.add(settlementEvent(row));
        }
        for (CanonRow row : safe(activity.canonEvents(runId, limit))) {
            events.add(canonEvent(row));
        }

        List<Event> filtered = events.stream()
                .filter(event -> chapterOrdinal == null || chapterOrdinal.equals(event.chapterOrdinal()))
                .sorted(Comparator.comparing((Event event) -> event.at() == null ? Instant.EPOCH : event.at())
                        .reversed())
                .limit(limit)
                .toList();
        return new BookRunActivityVo(current, progress, filtered);
    }

    /** 当前 */
    private static Current current(Run run, CurrentRow row, ActiveCallRow activeCall) {
        if (row == null) {
            return new Current(run.status(), run.waitingReason(), null, null, null, null,
                    activeCall == null ? null : activeCall.node(),
                    activeCall == null ? null : activeCall.startedAt(), active(activeCall));
        }
        String stage = row.taskStatus() == null ? null : row.stage();
        String node = activeCall != null && activeCall.node() != null ? activeCall.node() : roleOf(stage);
        Instant startedAt = activeCall != null && activeCall.startedAt() != null
                ? activeCall.startedAt() : row.stageStartedAt();
        return new Current(run.status(), run.waitingReason(), row.ordinal(), row.chapterKey(), stage, row.round(),
                node, startedAt, active(activeCall));
    }

    /** 有效 */
    private static ActiveModelCall active(ActiveCallRow row) {
        return row == null ? null : new ActiveModelCall(row.node(), row.reservedTokens(), row.startedAt());
    }

    /** 阶段事件 */
    private static Event stageEvent(StageRow row) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("stage", row.stage());
        data.put("round", row.round());
        data.put("tokens", row.tokens());
        data.put("costMs", row.elapsedMs());
        return new Event("stage:" + row.id(), row.at(), "STAGE", row.ordinal(), row.chapterKey(),
                stageLabel(row.stage(), row.round()), null, data);
    }

    /** 工具事件 */
    private static Event toolEvent(ToolRow row) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tool", row.tool());
        data.put("ok", row.ok());
        data.put("costMs", row.costMs());
        data.put("node", row.nodeId());
        return new Event("tool:" + row.id(), row.at(), "TOOL", row.ordinal(), row.chapterKey(),
                toolLabel(row.tool()), row.nodeId(), data);
    }

    /** 决策事件 */
    private static Event decisionEvent(DecisionRow row) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("action", row.action());
        data.put("status", row.status());
        data.put("reason", row.reason());
        data.put("rangeStart", row.rangeStart());
        data.put("rangeEnd", row.rangeEnd());
        Integer ordinal = row.ordinal() != null ? row.ordinal() : row.rangeStart();
        return new Event("decision:" + row.id(), row.at(), "DECISION", ordinal, row.chapterKey(),
                decisionLabel(row.action()), row.reason(), data);
    }

    /** 结算事件 */
    private static Event settlementEvent(SettlementRow row) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("core", row.core());
        data.put("rag", row.rag());
        data.put("wiki", row.wiki());
        return new Event("settlement:" + row.id(), row.at(), "SETTLEMENT", row.ordinal(), null,
                "第 " + row.ordinal() + " 章正典结算", null, data);
    }

    /** 正典事件 */
    private static Event canonEvent(CanonRow row) {
        List<Map<String, Object>> pages = parseWiki(row.wikiJson());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pages", pages);
        data.put("evidenceCount", row.evidenceCount() == null ? 0 : row.evidenceCount());
        String label = "参考正典 " + pages.size() + " 页";
        if (row.evidenceCount() != null && row.evidenceCount() > 0) {
            label += " / 证据 " + row.evidenceCount() + " 条";
        }
        return new Event("canon:" + row.id(), row.at(), "CANON", row.ordinal(), row.chapterKey(),
                label, null, data);
    }

    /** 解析Wiki */
    private static List<Map<String, Object>> parseWiki(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) {
                return List.of();
            }
            JsonArray array = root.getAsJsonArray();
            List<Map<String, Object>> pages = new ArrayList<>();
            for (JsonElement element : array) {
                if (element == null || !element.isJsonObject()) {
                    continue;
                }
                var object = element.getAsJsonObject();
                Map<String, Object> page = new LinkedHashMap<>();
                page.put("id", number(object, "id"));
                page.put("title", text(object, "title"));
                page.put("version", number(object, "version"));
                pages.add(page);
            }
            return pages;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    /** 数量 */
    private static Long number(com.google.gson.JsonObject object, String key) {
        try {
            return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsLong() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 文本 */
    private static String text(com.google.gson.JsonObject object, String key) {
        try {
            return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 阶段标签 */
    static String stageLabel(String stage, Integer round) {
        if (stage == null) {
            return "准备中";
        }
        return switch (stage) {
            case "PLANNING" -> "规划场景";
            case "WRITING" -> "写作" + roundLabel(round) + "完成";
            case "CRITIC" -> "评审" + roundLabel(round) + "完成";
            case "POLISHING" -> "润色完成";
            default -> stage + " 完成";
        };
    }

    /** 轮次标签 */
    private static String roundLabel(Integer round) {
        return round == null || round <= 0 ? "" : "第 " + round + " 轮";
    }

    /** 角色 */
    static String roleOf(String stage) {
        if (stage == null) {
            return null;
        }
        return switch (stage) {
            case "PLANNING" -> "PLANNER";
            case "WRITING" -> "WRITER";
            case "CRITIC" -> "CRITIC";
            case "POLISHING" -> "POLISHER";
            default -> stage;
        };
    }

    /** 工具标签（兼容历史点号工具名账本行） */
    static String toolLabel(String tool) {
        if (tool == null) {
            return "工具调用";
        }
        String canonical = ToolRegistry.canonicalName(tool);
        return switch (canonical) {
            case "blackboard_read" -> "读取任务黑板";
            case "canon_query" -> "查询正典事实";
            case "summary_get" -> "查询前情摘要";
            case "wiki_get" -> "查询正典页";
            case "evidence_search" -> "检索证据";
            case "proposal_emit" -> "提交设定提案";
            case "rulecheck_run" -> "规则校验";
            default -> canonical;
        };
    }

    /** 决策标签 */
    static String decisionLabel(String action) {
        if (action == null) {
            return "导演决策";
        }
        return switch (action) {
            case "REFINE_CHAPTER" -> "细化章卡";
            case "GENERATE_NEXT" -> "生成下一章";
            case "REWRITE_CHAPTER" -> "定向重写";
            case "REVIEW_RANGE" -> "范围审查";
            case "PROPOSE_PLAN_CHANGE" -> "规划变更提案";
            case "ASK_AUTHOR" -> "请求作者处理";
            case "FINISH" -> "范围完成";
            default -> action;
        };
    }

    /** 安全 */
    private static <T> List<T> safe(List<T> rows) {
        return rows == null ? List.of() : rows;
    }
}
