package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/** 书籍候选复用类 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCandidateReuse {
    record SourceVersion(long id, int revision, long snapshotId) {}

    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 修订号 */
    private final BookRunRevisionMapper revisions;
    /** 输入 */
    private final BookCreationContextService inputs;

    public BookCandidateReuse(BookCreationRunMapper runs, BookRunRevisionMapper revisions, BookCreationContextService inputs) {
        this.runs = runs;
        this.revisions = revisions;
        this.inputs = inputs;
    }

    /** 复制前缀 */
    @Transactional(propagation = Propagation.MANDATORY)
    public int copyPrefix(Run original, long successor, long targetPlanId, int start, int end, boolean trialEnabled) {
        var previous = runs.chapters(original.id()).stream()
                .collect(Collectors.toMap(BookCreationRunMapper.Chapter::ordinal, Function.identity()));
        boolean unconfirmedTrial = trialEnabled && original.trialEnabled() && !original.trialConfirmed();
        Map<Long, SourceVersion> linked = new HashMap<>();
        for (int ordinal = start; ordinal <= (unconfirmedTrial ? start : end); ordinal++) {
            var source = previous.get(ordinal);
            if (source == null || source.candidateId() == null || !source.continuityReady()
                    || !"READY".equals(source.status())) {
                break;
            }
            var key = UUID.fromString(source.chapterKey());
            var target = inputs.lockConfirmedItem(successor, key);
            if (target == null || target.ordinal() != ordinal) {
                break;
            }
            var saved = runs.candidate(original.id(), source.chapterKey());
            if (saved == null || saved.id() != source.candidateId()) {
                break;
            }
            var oldSnapshot = inputs.load(saved.snapshotId(), saved.fingerprint(), original.id(), key, original.bookId(), original.planId());
            var frozen = inputs.freeze(target);
            var newSnapshot = inputs.load(frozen.id(), frozen.fingerprint(), successor, key, original.bookId(), targetPlanId);
            if (!sameInputs(JsonUtil.toJson(oldSnapshot), JsonUtil.toJson(newSnapshot), linked)) {
                break;
            }
            var binding = new BookChapterExecutionService.Binding(successor, key, 1, frozen.id(), frozen.fingerprint());
            Long task = revisions.reuseTask(successor, JsonUtil.toJson(binding), "book-chapter:" + successor + ":" + key + ":1");
            if (task == null) {
                throw BookCreationContextService.conflict("后继任务已变化，复用候选未写入");
            }
            requireWrite(revisions.reuseResult(task, saved.id()));
            Long copy = revisions.reuseCandidate(successor, task, frozen.id(), saved.id());
            if (copy == null) {
                throw BookCreationContextService.conflict("原候选连续性已变化");
            }
            requireWrite(revisions.selectReused(successor, source.chapterKey(), task, copy));
            linked.put(copy, new SourceVersion(saved.id(), saved.revision(), saved.snapshotId()));
        }
        if (trialEnabled && !unconfirmedTrial && !linked.isEmpty()) {
            requireWrite(revisions.preserveTrial(successor));
        }
        return linked.size();
    }

    /** 相同输入 */
    static boolean sameInputs(String original, String successor, Map<Long, SourceVersion> linked) {
        var left = comparable(original);
        var right = comparable(successor);
        var predecessors = right.has("priorCandidates") && right.get("priorCandidates").isJsonArray()
                ? right.getAsJsonArray("priorCandidates") : null;
        List<JsonObject> linkedPredecessors = new ArrayList<>();
        if (predecessors != null) {
            for (var element : predecessors) {
                var version = element.getAsJsonObject();
                var source = linked.get(version.get("id").getAsLong());
                if (source == null) {
                    return false;
                }
                version.addProperty("id", source.id());
                version.addProperty("revision", source.revision());
                version.addProperty("snapshotId", source.snapshotId());
                linkedPredecessors.add(version);
            }
        }
        normalizePolishOnlyPredecessors(left, linkedPredecessors);
        return BookCreationSnapshot.fingerprint(left.toString()).equals(BookCreationSnapshot.fingerprint(right.toString()));
    }

    /**
     * L4 纯润色等价：来源前序候选仅文字变化（尾段 excerpt 与事实证据引用变化）时，
     * 若两侧连续性 State 等价（storyTime、摘要、事实三元组一致），规范化后参与比较；
     * 不等价或无 State 时保持严格比较（回退现状：不复用、重新生成）。
     */
    private static void normalizePolishOnlyPredecessors(JsonObject left, List<JsonObject> linkedSuccessors) {
        if (linkedSuccessors.isEmpty() || !left.has("priorCandidates") || !left.get("priorCandidates").isJsonArray()) {
            return;
        }
        var leftPredecessors = left.getAsJsonArray("priorCandidates");
        Map<Integer, JsonObject> byOrdinal = new HashMap<>();
        for (var element : leftPredecessors) {
            var entry = element.getAsJsonObject();
            if (entry.has("ordinal") && entry.get("ordinal").isJsonPrimitive()) {
                byOrdinal.put(entry.get("ordinal").getAsInt(), entry);
            }
        }
        for (int i = 0; i < linkedSuccessors.size(); i++) {
            var successor = linkedSuccessors.get(i);
            JsonObject source = successor.has("ordinal") && successor.get("ordinal").isJsonPrimitive()
                    ? byOrdinal.get(successor.get("ordinal").getAsInt())
                    : i < leftPredecessors.size() ? leftPredecessors.get(i).getAsJsonObject() : null;
            if (source == null) {
                continue;
            }
            var strippedSource = canonicalState(source.get("continuity"));
            var strippedSuccessor = canonicalState(successor.get("continuity"));
            if (strippedSource == null || strippedSuccessor == null
                    || !BookCreationSnapshot.fingerprint(strippedSource.toString())
                            .equals(BookCreationSnapshot.fingerprint(strippedSuccessor.toString()))) {
                continue;
            }
            source.remove("excerpt");
            successor.remove("excerpt");
            source.add("continuity", strippedSource);
            successor.add("continuity", strippedSuccessor);
        }
    }

    /** State 规范形：仅保留 storyTime、摘要（空白归一）与事实三元组（去证据引用、按三元组排序）；不合格返回 null。 */
    private static JsonObject canonicalState(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonObject()) {
            return null;
        }
        var state = element.getAsJsonObject();
        if (!state.has("schemaVersion") || !state.get("schemaVersion").isJsonPrimitive()
                || state.get("schemaVersion").getAsInt() != 1) {
            return null;
        }
        String summary = normalizeText(text(state, "summary"));
        if (summary.isEmpty() || !state.has("facts") || !state.get("facts").isJsonArray()) {
            return null;
        }
        record Fact(String kind, String subject, String detail) {}
        List<Fact> facts = new ArrayList<>();
        for (var entry : state.getAsJsonArray("facts")) {
            if (!entry.isJsonObject()) {
                return null;
            }
            var fact = entry.getAsJsonObject();
            facts.add(new Fact(normalizeText(text(fact, "kind")), normalizeText(text(fact, "subject")),
                    normalizeText(text(fact, "detail"))));
        }
        facts.sort(Comparator.comparing((Fact f) -> f.kind()).thenComparing(Fact::subject).thenComparing(Fact::detail));
        var result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("storyTime", normalizeText(text(state, "storyTime")));
        result.addProperty("summary", summary);
        var array = new JsonArray();
        for (var fact : facts) {
            var item = new JsonObject();
            item.addProperty("kind", fact.kind());
            item.addProperty("subject", fact.subject());
            item.addProperty("detail", fact.detail());
            array.add(item);
        }
        result.add("facts", array);
        return result;
    }

    /** 文本 */
    private static String text(JsonObject object, String field) {
        return object.has(field) && object.get(field).isJsonPrimitive()
                ? object.get(field).getAsString() : null;
    }

    /** 规范化文本 */
    private static String normalizeText(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    /** comparable */
    private static JsonObject comparable(String json) {
        var snapshot = JsonParser.parseString(json).getAsJsonObject();
        snapshot.remove("runId");
        snapshot.remove("planId");
        snapshot.remove("planVersion");
        return snapshot;
    }
}
