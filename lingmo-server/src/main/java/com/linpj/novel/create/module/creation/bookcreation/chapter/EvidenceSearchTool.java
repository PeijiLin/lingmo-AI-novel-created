package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.module.creation.agent.tool.AgentTool;
import com.linpj.novel.create.module.creation.agent.tool.AgentToolContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/**
 * A3.3 主动 RAG 工具 evidence_search：在章快照冻结的证据集合内检索（设计 4.4）。
 *
 * 快照内检索的意义：章内 Agent（Writer/Critic L2 或兼容 L1 适配）取到的证据
 * 与写作时实际使用的是同一不可变版本——不回读最新源、不混入其他版本，
 * 审查可回验 Writer 真正用过的证据。
 *
 * 参数仅查询文本与 topK（默认 4、上限 8）；作品/章节/快照身份由服务端上下文注入。
 * 快照缺失 → SNAPSHOT_CONTENT_MISSING（交导演补证新建尝试）；检索在集合内确定性完成。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class EvidenceSearchTool implements AgentTool {

    /** NAME */
    public static final String NAME = "evidence_search";

    /** 快照 */
    private final BookCreationContextService snapshots;
    /** 快照证据Searcher类 */
    private final SnapshotEvidenceSearcher searcher;

    public EvidenceSearchTool(BookCreationContextService snapshots, SnapshotEvidenceSearcher searcher) {
        this.snapshots = snapshots;
        this.searcher = searcher;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "检索本章可用的冻结证据（正典设定/前文摘录/参考素材）。"
                + "只返回本章快照内绑定版本的证据文本，供引用与核对。";
    }

    @Override
    public ToolCapability capability() {
        return new ToolCapability(Set.of("DIRECTOR", "PLANNER", "WRITER", "CRITIC"), true, true, true, true);
    }

    @Override
    public String inputSchema() {
        return """
                {"type":"object","properties":{
                  "query":{"type":"string","description":"检索文本（实体名或问题关键词）"},
                  "topK":{"type":"integer","description":"返回上限（默认 4，最大 8）"}
                },"required":["query"]}""";
    }

    @Override
    public Object execute(AgentToolContext context, String argumentsJson) {
        AgentTool.AgentContext ctx = context.toAgentContext();
        Map<String, Object> args = parseArgs(argumentsJson);
        String query = args.get("query") == null ? "" : String.valueOf(args.get("query"));
        Integer topK = args.get("topK") instanceof Number n ? n.intValue() : null;
        Long snapshotId = ctx.snapshotId();
        if (snapshotId == null) {
            return "SNAPSHOT_CONTENT_MISSING：当前执行未绑定章快照，不能检索证据";
        }
        Long bookId = ctx.bookId();
        if (bookId == null) {
            return "SNAPSHOT_CONTENT_MISSING：当前执行未绑定作品作用域";
        }
        var bound = snapshotBinding(ctx);
        if (bound == null) {
            return "SNAPSHOT_CONTENT_MISSING：当前执行缺少快照绑定（bookRunId/chapterKey/fingerprint/planId）";
        }
        BookCreationSnapshot snapshot;
        try {
            snapshot = snapshots.load(snapshotId, bound.fingerprint(), bound.runId(), bound.chapterKey(), bookId,
                    bound.planId());
        } catch (Exception e) {
            return "SNAPSHOT_CONTENT_MISSING：章快照不可用（" + e.getMessage() + "）";
        }
        if (snapshot == null) {
            return "SNAPSHOT_CONTENT_MISSING：章快照不存在或指纹不匹配";
        }
        if (snapshot.evidence() == null || snapshot.evidence().isEmpty()) {
            return "EVIDENCE_OUT_OF_SCOPE：本章快照未冻结任何证据，需由导演补证后新建尝试";
        }
        var hits = searcher.search(snapshot, query, topK);
        if (hits.isEmpty()) {
            return "空召回：冻结证据集合内无匹配（可换关键词重试，不能越界检索最新源）";
        }
        // 证据型条目：Registry 落回执后注入 evidenceId（引文协议）
        List<Map<String, Object>> entries = new ArrayList<>(hits.size());
        for (var hit : hits) {
            var evidence = hit.evidence();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("kind", evidence.kind());
            entry.put("id", evidence.id());
            if (evidence.pageId() != null) {
                entry.put("pageId", evidence.pageId());
            }
            if (evidence.chapterOrdinal() != null) {
                entry.put("chapterOrdinal", evidence.chapterOrdinal());
            }
            entry.put("sourceVersion", evidence.sourceVersion());
            entry.put("text", evidence.text());
            entry.put("score", hit.score());
            entries.add(entry);
        }
        return entries;
    }

    /** 快照绑定信息由服务端上下文注入（bookRunId/chapterKey/fingerprint/planId） */
    private record Binding(long runId, UUID chapterKey, String fingerprint, long planId) {}

    /** 快照绑定 */
    private static Binding snapshotBinding(AgentTool.AgentContext ctx) {
        Long runId = numeric(ctx.get("bookRunId"));
        Long planId = numeric(ctx.get("planId"));
        Object chapterKey = ctx.get("chapterKey");
        Object fingerprint = ctx.get("fingerprint");
        if (runId == null || planId == null || chapterKey == null || fingerprint == null) {
            return null;
        }
        try {
            return new Binding(runId, UUID.fromString(String.valueOf(chapterKey)), String.valueOf(fingerprint), planId);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** numeric */
    private static Long numeric(Object value) {
        return value instanceof Number n ? n.longValue() : null;
    }

    /** 解析参数 */
    private static Map<String, Object> parseArgs(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return Map.of();
        }
        try {
            JsonObject parsed = JsonParser.parseString(argumentsJson).getAsJsonObject();
            Map<String, Object> args = new LinkedHashMap<>();
            for (var entry : parsed.entrySet()) {
                var value = entry.getValue();
                args.put(entry.getKey(), value.isJsonPrimitive() ? value.getAsString() : value.toString());
            }
            return args;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }
}
