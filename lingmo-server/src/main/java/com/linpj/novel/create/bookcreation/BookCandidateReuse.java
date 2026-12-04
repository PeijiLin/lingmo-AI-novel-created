package com.linpj.novel.create.bookcreation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Run;
import com.linpj.novel.create.mapper.novel.BookRunRevisionMapper;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.linpj.novel.create.bookcreation.BookRunAdvancer.requireWrite;

@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCandidateReuse {
    record SourceVersion(long id, int revision, long snapshotId) {}

    private final BookCreationRunMapper runs;
    private final BookRunRevisionMapper revisions;
    private final BookCreationContextService inputs;

    public BookCandidateReuse(BookCreationRunMapper runs, BookRunRevisionMapper revisions, BookCreationContextService inputs) {
        this.runs = runs;
        this.revisions = revisions;
        this.inputs = inputs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    int copyPrefix(Run original, long successor, long targetPlanId, int start, int end, boolean trialEnabled) {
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

    static boolean sameInputs(String original, String successor, Map<Long, SourceVersion> linked) {
        var left = comparable(original);
        var right = comparable(successor);
        var predecessors = right.getAsJsonArray("priorCandidates");
        for (var element : predecessors) {
            var version = element.getAsJsonObject();
            var source = linked.get(version.get("id").getAsLong());
            if (source == null) {
                return false;
            }
            version.addProperty("id", source.id());
            version.addProperty("revision", source.revision());
            version.addProperty("snapshotId", source.snapshotId());
        }
        return BookCreationSnapshot.fingerprint(left.toString()).equals(BookCreationSnapshot.fingerprint(right.toString()));
    }

    private static JsonObject comparable(String json) {
        var snapshot = JsonParser.parseString(json).getAsJsonObject();
        snapshot.remove("runId");
        snapshot.remove("planId");
        snapshot.remove("planVersion");
        return snapshot;
    }
}
