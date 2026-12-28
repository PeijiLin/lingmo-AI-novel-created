package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookAdoptionMapper;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest.Selection;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionVo;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionVo.Adopted;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.DraftMarkdown;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.postgresql.util.PGobject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.outbox.CreationOutbox;

/** 书籍采纳服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookAdoptionService {
    /** SETTLEMENTEVENT */
    public static final String SETTLEMENT_EVENT = "BOOK_CHAPTER_SETTLEMENT";
    /** TRIAL */
    private static final String TRIAL = "TRIAL";
    /** ADOPTABLE集合 */
    private static final Set<String> ADOPTABLE = Set.of("READY", "PAUSED", "NEEDS_ATTENTION", "CANCELLED");

    /** 书籍 */
    private final BookPlanMapper books;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 修订号 */
    private final BookRunRevisionMapper revisions;
    /** 草稿 */
    private final CreateBookMapper drafts;
    /** 章节 */
    private final BookChapterExecutionMapper chapters;
    /** 输入 */
    private final BookCreationContextService inputs;
    /** 采纳 */
    private final BookAdoptionMapper adoption;
    /** 所有权 */
    private final BookOwnershipService ownership;
    /** 发件箱 */
    private final CreationOutbox outbox;

    public BookAdoptionService(BookPlanMapper books, BookCreationRunMapper runs, BookRunRevisionMapper revisions,
                               CreateBookMapper drafts, BookChapterExecutionMapper chapters, BookCreationContextService inputs,
                               BookAdoptionMapper adoption, BookOwnershipService ownership, CreationOutbox outbox) {
        this.books = books;
        this.runs = runs;
        this.revisions = revisions;
        this.drafts = drafts;
        this.chapters = chapters;
        this.inputs = inputs;
        this.adoption = adoption;
        this.ownership = ownership;
        this.outbox = outbox;
    }

    record Ready(Selection selection, int ordinal, BookCreationRunMapper.Candidate candidate,
                 BookCreationSnapshot snapshot, CreateBook draft) {}
    /** 结算事件记录类 */
    public record SettlementEvent(long settlementId, long bookId, long chapterId, long contentRevision, int ordinal) {}

    /** 采纳 */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BookAdoptionVo adopt(long bookId, long runId, BookAdoptionRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "缺少采用请求");
        }
        request.validate();
        long operatorId = ownership.requireCurrentUser();
        if (books.lockBook(bookId) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        }
        long authorId = ownership.requireOwnedBook(bookId).getAuthorId();
        var run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        }
        String fingerprint = BookCreationSnapshot.fingerprint(JsonUtil.toJson(List.of("ADOPT", request)));
        var receipt = adoption.receipt(runId, request.expectedVersion());
        if (receipt != null && fingerprint.equals(receipt.fingerprint()) && receipt.result() != null) {
            return JsonUtil.fromJson(receipt.result(), BookAdoptionVo.class);
        }
        if (receipt != null || run.version() != request.expectedVersion()) {
            throw conflict(run, "RUN_VERSION", null, null, null, "整书任务版本已变化，请刷新后重试");
        }
        boolean adoptable = ADOPTABLE.contains(run.status())
                || ("WAITING_CONFIRMATION".equals(run.status()) && TRIAL.equals(run.waitingReason()));
        if (!adoptable || "SUPERSEDED".equals(run.closeReason())
                || revisions.hasLiveWork(runId)) {
            throw conflict(run, "RUN_STATUS", null, null, null, "任务尚在执行或已封存，当前不可采用");
        }

        var stored = drafts.selectList(new LambdaQueryWrapper<CreateBook>().eq(CreateBook::getBookId, bookId)
                .orderByAsc(CreateBook::getNumber).last("FOR UPDATE"));
        var byNumber = stored.stream().filter(d -> d.getNumber() != null)
                .collect(Collectors.toMap(CreateBook::getNumber, Function.identity(), (first, duplicate) -> {
                    throw conflict(run, "DRAFT_VERSION", null, first.getNumber(), first, "作品存在重复章号");
                }));
        var items = runs.chapters(runId).stream().collect(Collectors.toMap(BookCreationRunMapper.Chapter::ordinal,
                Function.identity()));
        var prefix = verifyPrefix(run, byNumber, items);
        long start = prefix.startOrdinal();
        List<Ready> ready = new ArrayList<>();
        for (int index = 0; index < request.chapters().size(); index++) {
            var chosen = request.chapters().get(index);
            long ordinal = (long) start + index;
            if (ordinal > run.endOrdinal()) {
                throw conflict(run, "NON_CONTIGUOUS", chosen.chapterKey(), null, null, "采用范围超出当前未采用章节");
            }
            ready.add(validate(run, chosen, (int) ordinal, items.get((int) ordinal), byNumber.get((int) ordinal)));
        }
        if (prefix.rebasedBaseline() != null && runs.updateBaseline(run.id(), prefix.rebasedBaseline()) != 1) {
            throw conflict(run, "BASELINE_CHANGED", null, null, null, "整书任务的续写基线无效");
        }

        var result = new ArrayList<Adopted>();
        for (Ready chapter : ready) {
            result.add(write(run, chapter, authorId, operatorId));
        }
        requireWrite(runs.transition(run.id(), run.version(), run.status(), run.waitingReason(), run.closeReason()));
        var response = new BookAdoptionVo(run.version() + 1, List.copyOf(result), List.of());
        requireWrite(adoption.record(runId, request.expectedVersion(), fingerprint, JsonUtil.toJson(response)));
        return response;
    }

    /** 前缀记录类 */
    private record Prefix(long startOrdinal, String rebasedBaseline) {}

    /** 校验前缀 */
    private Prefix verifyPrefix(Run run, Map<Integer, CreateBook> byNumber, Map<Integer, BookCreationRunMapper.Chapter> items) {
        var baseline = JsonUtil.fromJson(run.baseline(), BookContinuationBaseline.class);
        if (baseline == null || baseline.prefix() == null || baseline.startOrdinal() != run.startOrdinal()
                || baseline.prefix().size() != run.startOrdinal() - 1) {
            throw conflict(run, "BASELINE_CHANGED", null, null, null, "整书任务的续写基线无效");
        }
        // 基线前缀按当前正文重算：作者可能在任务创建后修订过前文，基线里的修订号会过期；
        // 实际冻结输入由候选快照承载，validate 会比对新快照与候选快照，前文改会发生 SNAPSHOT_CHANGED。
        // 采用成功后把重绑后的修订号写回 run.baseline，后续采用/重写再按冻结基线严格校验。
        var adopted = chapters.adoptedDrafts(run.id(), run.endOrdinal());
        int ordinal = 1;
        var refreshed = new ArrayList<DraftRef>();
        for (DraftRef reference : baseline.prefix()) {
            var actual = byNumber.get(ordinal);
            verifyRecordedDraft(run, reference, actual, ordinal, null, true);
            refreshed.add(new DraftRef(actual.getId(), ordinal, actual.getContentRevision()));
            ordinal++;
        }
        for (DraftRef reference : adopted) {
            var item = items.get(ordinal);
            if (item == null || !"ADOPTED".equals(item.status())) {
                throw conflict(run, "BASELINE_CHANGED", null, ordinal, byNumber.get(ordinal), "已采用记录不是连续前缀");
            }
            verifyRecordedDraft(run, reference, byNumber.get(ordinal), ordinal, UUID.fromString(item.chapterKey()), false);
            if (ordinal == Integer.MAX_VALUE) {
                String rebased = rebasedBaseline(baseline, refreshed);
                return new Prefix((long) ordinal + 1, rebased);
            }
            ordinal++;
        }
        String rebased = rebasedBaseline(baseline, refreshed);
        return new Prefix(ordinal, rebased);
    }

    /** rebased基线 */
    private static String rebasedBaseline(BookContinuationBaseline baseline, List<DraftRef> refreshed) {
        if (refreshed.equals(baseline.prefix())) {
            return null;
        }
        return JsonUtil.toJson(new BookContinuationBaseline(baseline.startOrdinal(), List.copyOf(refreshed),
                baseline.placeholders() == null ? List.of() : baseline.placeholders()));
    }

    /** 校验已记录草稿 */
    private static void verifyRecordedDraft(Run run, DraftRef reference, CreateBook actual, int ordinal, UUID key, boolean rebindPrior) {
        if (reference.ordinal() != ordinal || actual == null
                || !Objects.equals(actual.getId(), reference.draftId())
                || empty(actual)) {
            throw conflict(run, "BASELINE_CHANGED", key, ordinal, actual, "前文正文版本已变化，请重新核对续写基线");
        }
        if (!rebindPrior && !Objects.equals(actual.getContentRevision(), reference.contentRevision())) {
            throw conflict(run, "BASELINE_CHANGED", key, ordinal, actual, "前文正文版本已变化，请重新核对续写基线");
        }
    }

    /** 校验 */
    private Ready validate(Run run, Selection chosen, int ordinal, BookCreationRunMapper.Chapter item, CreateBook actual) {
        var key = chosen.chapterKey();
        if (item == null || !key.toString().equals(item.chapterKey())) {
            throw conflict(run, "NON_CONTIGUOUS", key, ordinal, actual, "请从首个未采用章节按章序选择连续范围");
        }
        if (!"READY".equals(item.status()) || !item.continuityReady()
                || !Objects.equals(item.candidateId(), chosen.candidateId()) || item.attempt() != chosen.candidateRevision()) {
            throw conflict(run, "CANDIDATE_CHANGED", key, ordinal, actual, "候选已换版、失效或尚未通过连续性检查");
        }
        var candidate = runs.candidate(run.id(), key.toString());
        if (candidate == null || candidate.id() != chosen.candidateId()
                || candidate.revision() != chosen.candidateRevision() || ChapterText.isEmpty(candidate.content())) {
            throw conflict(run, "CANDIDATE_CHANGED", key, ordinal, actual, "候选正文已变化");
        }
        BookCreationSnapshot snapshot;
        try {
            snapshot = inputs.load(candidate.snapshotId(), candidate.fingerprint(), run.id(), key, run.bookId(), run.planId());
        } catch (BusinessException e) {
            throw conflict(run, "SNAPSHOT_CHANGED", key, ordinal, actual, e.getMessage());
        }
        if (!Objects.equals(snapshot.placeholderId(), chosen.draftId())
                || !Objects.equals(snapshot.placeholderRevision(), chosen.expectedContentRevision())
                || (actual != null && (!Objects.equals(actual.getId(), chosen.draftId())
                    || !Objects.equals(actual.getContentRevision(), chosen.expectedContentRevision())))) {
            throw conflict(run, "DRAFT_VERSION", key, ordinal, actual, "目标草稿已新增、填入正文或修改，原稿保持可编辑");
        }
        var bound = inputs.lockConfirmedItem(run.id(), key);
        BookCreationContextService.Frozen current;
        try {
            current = bound == null ? null : inputs.freezeForAdoption(bound);
        } catch (BusinessException e) {
            throw conflict(run, "SNAPSHOT_CHANGED", key, ordinal, actual, e.getMessage());
        }
        if (current == null || current.id() != candidate.snapshotId() || !current.fingerprint().equals(candidate.fingerprint())) {
            throw conflict(run, "SNAPSHOT_CHANGED", key, ordinal, actual,
                    "候选使用的前文、章卡或证据已变化，请通过定向重写重新生成候选后采用");
        }
        return new Ready(chosen, ordinal, candidate, snapshot, actual);
    }

    /** 写入 */
    private Adopted write(Run run, Ready chapter, long authorId, long operatorId) {
        var selection = chapter.selection();
        String text = chapter.candidate().content();
        String document = document(text);
        int words = ChapterText.countWords(text);
        Long draftId = selection.draftId();
        long version;
        // 草稿不存在（占位章被删）或无占位绑定：创建新草稿
        if (draftId == null || chapter.draft() == null) {
            draftId = adoption.insertDraft(run.bookId(), chapter.ordinal(), authorId, chapter.snapshot().card().title(),
                    document, words);
            if (draftId == null) {
                throw conflict(run, "DRAFT_VERSION", selection.chapterKey(), chapter.ordinal(), null, "章号已被占用");
            }
            version = 1;
        } else {
            if (adoption.fillPlaceholder(run.bookId(), draftId, chapter.ordinal(), selection.expectedContentRevision(),
                    document, words) != 1) {
                throw conflict(run, "DRAFT_VERSION", selection.chapterKey(), chapter.ordinal(), chapter.draft(), "草稿版本已变化，请清空草稿后重试");
            }
            version = Math.incrementExact(selection.expectedContentRevision());
        }
        Long settlement = adoption.insertSettlement(run.bookId(), run.id(), chapter.ordinal(), selection.candidateId(),
                draftId, version, document, operatorId);
        if (settlement == null || adoption.markAdopted(run.id(), selection.chapterKey().toString(), selection.candidateId(),
                selection.candidateRevision()) != 1) {
            throw conflict(run, "CANDIDATE_CHANGED", selection.chapterKey(), chapter.ordinal(), chapter.draft(), "采用前候选状态已变化");
        }
        outbox.enqueue("chapter-settlement:" + draftId + ":" + version, SETTLEMENT_EVENT, String.valueOf(run.bookId()),
                new SettlementEvent(settlement, run.bookId(), draftId, version, chapter.ordinal()));
        return new Adopted(selection.chapterKey(), chapter.ordinal(), selection.candidateId(), selection.candidateRevision(),
                draftId, version);
    }

    /** 文档 */
    static String document(String text) {
        return JsonUtil.toJson(DraftMarkdown.document(text));
    }

    /** 空 */
    private static boolean empty(CreateBook draft) {
        return ChapterText.isEmpty(ChapterText.plainText(draft.getContent()));
    }

    /** 空占位符 */
    private static boolean emptyPlaceholder(CreateBook draft) {
        Object content = draft.getContent();
        if (content == null) {
            return true;
        }
        if (content instanceof String plain && !plain.stripLeading().startsWith("{")
                && !plain.stripLeading().startsWith("[")) {
            return ChapterText.isEmpty(plain);
        }
        try {
            String json;
            if (content instanceof PGobject pg) {
                json = pg.getValue();
            } else if (content instanceof String || content instanceof JsonNode) {
                json = content.toString();
            } else {
                json = JsonUtil.toJson(content);
            }
            return inert(JsonParser.parseString(json));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** inert */
    private static boolean inert(JsonElement node) {
        if (node.isJsonNull()) {
            return true;
        }
        if (node.isJsonPrimitive()) {
            return node.getAsJsonPrimitive().isString() && ChapterText.isEmpty(node.getAsString());
        }
        if (node.isJsonArray()) {
            for (var child : node.getAsJsonArray()) {
                if (!inert(child)) {
                    return false;
                }
            }
            return true;
        }
        var element = node.getAsJsonObject();
        var type = element.get("type");
        if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) {
            return false;
        }
        return switch (type.getAsString()) {
            case "doc", "paragraph" -> !element.has("text")
                    && (!element.has("content") || (element.get("content").isJsonArray() && inert(element.get("content"))));
            case "text" -> element.has("text") && inert(element.get("text")) && !element.has("content");
            default -> false;
        };
    }

    /** 冲突 */
    private static Conflict conflict(Run run, String type, UUID key, Integer ordinal, CreateBook draft, String message) {
        var item = new BookAdoptionVo.Conflict(type, key, ordinal, draft == null ? null : draft.getId(),
                draft == null ? null : draft.getContentRevision(), message);
        return new Conflict(run.version(), item);
    }

    /** 冲突类 */
    public static final class Conflict extends BusinessException {
        /** 结果 */
        private final BookAdoptionVo result;

        /** 冲突 */
        Conflict(long version, BookAdoptionVo.Conflict conflict) {
            super(ErrorCode.CONFLICT_ERROR, conflict.message());
            result = new BookAdoptionVo(version, List.of(), List.of(conflict));
        }

        public BookAdoptionVo result() {
            return result;
        }
    }
}
