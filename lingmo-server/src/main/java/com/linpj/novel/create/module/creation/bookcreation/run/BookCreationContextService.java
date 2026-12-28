package com.linpj.novel.create.module.creation.bookcreation.run;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.google.gson.JsonParser;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.kb.mapper.NovelKbSourceMapper;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.worldstate.rule.BookRuleFactsReader;
import com.linpj.novel.create.module.kb.ingest.ChunkingService;
import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.SummaryTreeService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.*;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookBibleService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookChapterExecutionService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuation;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity;

/** 书籍创建上下文服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationContextService {
    /** EVIDENCELIMIT */
    private static final int EVIDENCE_LIMIT = 4;

    /** 书籍章节执行数据访问接口 */
    private final BookChapterExecutionMapper storage;
    /** 书籍 */
    private final BookInfoMapper books;
    /** 草稿 */
    private final CreateBookMapper drafts;
    /** Wiki */
    private final WikiPageService wiki;
    /** 检索 */
    private final RetrievalRouter retrieval;
    /** 块 */
    private final NovelRagChunkMapper chunks;
    /** 来源 */
    private final NovelKbSourceMapper sources;
    /** 规则 */
    private final BookRuleFactsReader rules;
    /** Chunking服务 */
    private final ChunkingService chunking;
    /** 修订号 */
    private final BookRunRevisionMapper revisions;
    /** 计划 */
    private final BookPlanMapper plans;
    /** 设定集消费（P1）：写作快照的人物简报来源于最新 CONFIRMED 设定集（可空）。 */
    private final BookBibleService bibles;

    public BookCreationContextService(BookChapterExecutionMapper storage, BookInfoMapper books, CreateBookMapper drafts,
                                      WikiPageService wiki, RetrievalRouter retrieval, NovelRagChunkMapper chunks,
                                      NovelKbSourceMapper sources, BookRuleFactsReader rules, ChunkingService chunking,
                                      BookRunRevisionMapper revisions, BookPlanMapper plans, BookBibleService bibles) {
        this.storage = storage;
        this.books = books;
        this.drafts = drafts;
        this.wiki = wiki;
        this.retrieval = retrieval;
        this.chunks = chunks;
        this.sources = sources;
        this.rules = rules;
        this.chunking = chunking;
        this.revisions = revisions;
        this.plans = plans;
        this.bibles = bibles;
    }

    /** 冻结记录类 */
    public record Frozen(long id, String fingerprint) {}

    /** 锁定已确认项目 */
    public BookChapterExecutionMapper.Item lockConfirmedItem(long runId, UUID chapterKey) {
        return storage.lockItem(runId, chapterKey.toString());
    }

    /** 卡片 */
    List<BookChapterExecutionMapper.Card> cards(long runId, UUID chapterKey) {
        return storage.cards(runId, chapterKey.toString());
    }

    /** 已采纳草稿 */
    List<BookContinuationBaseline.DraftRef> adoptedDrafts(long runId, int through) {
        return storage.adoptedDrafts(runId, through);
    }

    /** 匹配执行 */
    boolean matchesExecution(long runId, UUID chapterKey, long taskId) {
        var item = lockConfirmedItem(runId, chapterKey);
        if (item == null || !Objects.equals(item.executionTaskId(), taskId)) {
            return false;
        }
        var bound = BookChapterExecutionService.parse(storage.chapterParams(taskId));
        if (bound.runId() != runId || !chapterKey.equals(bound.chapterKey()) || bound.attempt() != item.attempt()) {
            return false;
        }
        var current = freeze(item);
        return current.id() == bound.snapshotId() && current.fingerprint().equals(bound.fingerprint());
    }

    /** freeze */
    @Transactional(propagation = Propagation.MANDATORY)
    public Frozen freeze(BookChapterExecutionMapper.Item item) {
        return freeze(item, false);
    }

    /**
     * 采用校验时读取当前前文并重算快照：基线前缀修订号可能因作者在任务创建后改稿而过期，
     * 但候选快照已冻结实际使用的正文版本；调用方必须再比对候选快照指纹，前文被改写会触发快照冲突。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Frozen freezeForAdoption(BookChapterExecutionMapper.Item item) {
        return freeze(item, true);
    }

    /** freeze */
    private Frozen freeze(BookChapterExecutionMapper.Item item, boolean allowPriorRebind) {
        var executionCard = storage.latestCard(item.runId(), item.chapterKey());
        if (executionCard == null) {
            storage.insertInitialCard(item.runId(), item.chapterKey(), item.card());
            executionCard = new BookChapterExecutionMapper.Card(1, item.card());
        }
        var key = UUID.fromString(item.chapterKey());
        ChapterCard card = JsonUtil.fromJson(executionCard.card(), ChapterCard.class);
        boolean initialCard = executionCard.revision() == 1;
        if (card == null || !key.equals(card.chapterKey()) || card.targetWords() == null || card.targetWords() <= 0
                || (item.attempt() == 0 && !initialCard)
                || (initialCard && (!Objects.equals(card.targetWords(), item.targetWords())
                        || !card.equals(JsonUtil.fromJson(item.card(), ChapterCard.class))))) {
            throw conflict("执行章卡与确认规划不匹配");
        }
        Intent intent = JsonUtil.fromJson(item.intent(), Intent.class);
        var book = books.selectById(item.bookId());
        if (book == null || intent == null) {
            throw conflict("缺少作品或确认规划");
        }
        var previous = verifyDrafts(item, allowPriorRebind);
        var predecessors = readCandidates(item, previous);
        var pages = wiki.listCanonPages(item.bookId()).stream()
                .filter(page -> Objects.equals(page.getBookId(), item.bookId()) && "CANON".equals(page.getStatus()))
                .sorted(Comparator.comparing(NovelWikiPage::getId)).toList();
        var canon = pages.stream().map(p -> new Wiki(p.getId(), p.getVersion(), p.getTitle(), p.getCanonical())).toList();
        var recall = retrieval.retrieveWithStatus(item.bookId(),
                card.title() + "\n" + card.objective() + "\n" + card.plotTurn(), EVIDENCE_LIMIT * 3);
        var evidence = verifyEvidence(item.bookId(), recall, pages, previous);
        boolean adoptedChronology = previous.isEmpty() || BookContinuity.adoptedCanAnchor(card.storyTime(), predecessors);
        var facts = rules.read(item.bookId(), item.ordinal(), adoptedChronology ? previous : List.of(), pages);
        if (!adoptedChronology) {
            facts = facts.withoutUnverifiedChronology();
        }
        var source = revisions.rewrite(item.runId(), item.chapterKey());
        var rewrite = source == null ? null : new RewriteSource(source.candidateId(), source.text(), source.feedback());
        var snapshot = new BookCreationSnapshot(1, item.runId(), item.bookId(), item.planId(), item.planVersion(),
                key, item.ordinal(), executionCard.revision(), card, item.placeholderId(), item.placeholderRevision(),
                intent.pov(), intent.style(), intent.lockedConstraints() == null ? List.of() : intent.lockedConstraints(),
                book.getWorldSetting(), previous, canon, predecessors, facts, evidence, recall.similarityDegraded(), rewrite,
                planOutline(item));
        String json = JsonUtil.toJson(snapshot);
        String fingerprint = fingerprint(json);
        Long id = storage.findSnapshotId(item.runId(), item.chapterKey(), fingerprint);
        if (id == null) {
            id = storage.insertSnapshot(item.runId(), item.chapterKey(), executionCard.revision(), fingerprint, json);
        }
        return new Frozen(id, fingerprint);
    }

    /** 加载 */
    public BookCreationSnapshot load(long id, String fingerprint, long runId, UUID chapterKey, long bookId, long planId) {
        return decode(storage.findSnapshot(id), fingerprint, runId, chapterKey, bookId, planId);
    }

    /** 解码 */
    private static BookCreationSnapshot decode(BookChapterExecutionMapper.Snapshot row, String fingerprint, long runId,
                                               UUID chapterKey, long bookId, long planId) {
        if (row == null || row.runId() != runId || !chapterKey.toString().equals(row.chapterKey())
                || !fingerprint.equals(row.fingerprint()) || !fingerprint.equals(fingerprint(row.snapshot()))) {
            throw conflict("候选输入快照缺失或指纹不匹配");
        }
        BookCreationSnapshot snapshot;
        try {
            snapshot = JsonUtil.fromJson(row.snapshot(), BookCreationSnapshot.class);
        } catch (RuntimeException e) {
            throw conflict("候选输入快照格式无效");
        }
        if (snapshot == null || snapshot.schemaVersion() != 1 || snapshot.runId() != runId
                || snapshot.bookId() != bookId || snapshot.planId() != planId || !chapterKey.equals(snapshot.chapterKey())
                || snapshot.cardRevision() != row.cardRevision() || snapshot.card() == null
                || !chapterKey.equals(snapshot.card().chapterKey()) || snapshot.ruleFacts() == null
                || snapshot.evidence() == null || snapshot.priorDrafts() == null || snapshot.priorCandidates() == null
                || snapshot.wiki() == null || snapshot.lockedConstraints() == null) {
            throw conflict("候选输入快照不完整");
        }
        return snapshot;
    }

    /** 计划大纲 */
    private BookOutline planOutline(BookChapterExecutionMapper.Item item) {
        // 优先用最新 CONFIRMED 设定集的大纲（作者确认过的世界观/主线/结局）；
        // 无设定集时回退规划自身的大纲字段。
        BookBibleContent bible = null;
        try {
            bible = bibles.confirmedContent(item.bookId());
        } catch (RuntimeException ignored) {
            bible = null;
        }
        BookPlanContent content = null;
        var row = plans.find(item.bookId(), item.planId());
        if (row != null && row.outline() != null && !row.outline().isBlank()) {
            try {
                content = JsonUtil.fromJson(row.outline(), BookPlanContent.class);
            } catch (RuntimeException ignored) {
                content = null;
            }
        }
        // 设定集优先补空字段：主线/结局/人物弧光没填的用规划值兜底
        String mainPlot = orElse(bible == null ? null : bible.mainPlot(), content == null ? null : content.mainPlot());
        String ending = orElse(bible == null ? null : bible.endingDirection(),
                content == null ? null : content.endingDirection());
        List<String> arcs = bible != null && bible.characterArcs() != null && !bible.characterArcs().isEmpty()
                ? bible.characterArcs()
                : content == null ? null : content.characterArcs();
        if (mainPlot == null && ending == null && (arcs == null || arcs.isEmpty())) {
            return null;
        }
        return new BookOutline(mainPlot, arcs, ending);
    }

    /** Else */
    private static String orElse(String primary, String fallback) {
        return primary != null && !primary.isBlank() ? primary : fallback;
    }

    /** 校验草稿 */
    private List<PriorDraft> verifyDrafts(BookChapterExecutionMapper.Item item, boolean allowPriorRebind) {
        var baseline = JsonUtil.fromJson(item.baseline(), BookContinuationBaseline.class);
        var confirmed = JsonUtil.fromJson(item.continuation(), BookContinuationBaseline.class);
        if (baseline == null || baseline.prefix() == null || confirmed == null || confirmed.prefix() == null
                || baseline.startOrdinal() != baseline.prefix().size() + 1 || baseline.startOrdinal() > item.ordinal()
                || baseline.prefix().size() < confirmed.prefix().size()
                || !baseline.prefix().subList(0, confirmed.prefix().size()).equals(confirmed.prefix())) {
            throw conflict("续写正文基线缺失或与确认规划冲突");
        }
        // 前文批量行只投影元数据列（旧实现把 1..ordinal 全部全文读出、逐行 plainText，O(全书) 且随章数平方增长）：
        // 绑定/已采纳行在绑定与采纳时已验非空，修订号相等即证明内容未变，非空判断对它们冗余；
        // 真正需要全文的只有最近 RECENT 章摘录与越界行，下面按 id 定点补取（≤少量行）。
        var rows = drafts.selectList(new LambdaQueryWrapper<CreateBook>()
                .select(CreateBook::getId, CreateBook::getBookId, CreateBook::getNumber,
                        CreateBook::getTitle, CreateBook::getContentRevision)
                .eq(CreateBook::getBookId, item.bookId())
                .between(CreateBook::getNumber, 1, item.ordinal()).orderByAsc(CreateBook::getNumber));
        var byOrdinal = rows.stream().collect(Collectors.groupingBy(CreateBook::getNumber));
        int prefixSize = baseline.prefix().size();
        int recentFrom = Math.max(0, prefixSize - SummaryTreeService.RECENT_CHAPTERS);
        var recentPlainById = plainTextById(baseline.prefix().subList(recentFrom, prefixSize).stream()
                .map(BookContinuationBaseline.DraftRef::draftId).toList());
        // 本任务尚未采用任何章时，前文（起点之前的已采用正文）按当前正文重读：作者可能在任务
        // 创建后修订过前文，绑定修订号不应阻断续写。采用校验时也允许重绑过期基线（allowPriorRebind），
        // 但调用方会用新快照比对候选快照指纹，前文在候选生成后被改写仍会触发快照冲突；
        // 其他已有采用章的场景保持冻结，避免新生成候选的输入被静默改变。
        var adopted = adoptedDrafts(item.runId(), item.ordinal());
        boolean rebindPrior = allowPriorRebind || adopted == null || adopted.isEmpty();
        List<PriorDraft> verified = new ArrayList<>();
        for (int i = 0; i < prefixSize; i++) {
            var ref = baseline.prefix().get(i);
            var found = byOrdinal.getOrDefault(i + 1, List.of());
            if (ref.ordinal() != i + 1 || found.size() != 1) {
                throw conflict("缺少已绑定的前文正文，第 " + (i + 1) + " 章");
            }
            CreateBook row = found.get(0);
            if (!Objects.equals(row.getId(), ref.draftId()) || !Objects.equals(row.getBookId(), item.bookId())) {
                throw conflict("已绑定的前文正文版本冲突，第 " + ref.ordinal() + " 章");
            }
            if (!rebindPrior && !Objects.equals(row.getContentRevision(), ref.contentRevision())) {
                throw conflict("已绑定的前文正文版本冲突，第 " + ref.ordinal() + " 章");
            }
            String excerpt = null;
            if (i >= recentFrom) {
                String plain = recentPlainById.get(row.getId());
                if (ChapterText.isEmpty(plain)) {
                    throw conflict("已绑定的前文正文版本冲突，第 " + ref.ordinal() + " 章");
                }
                excerpt = BookContinuation.endOf(plain);
            }
            verified.add(new PriorDraft(row.getId(), row.getNumber(), row.getContentRevision(), row.getTitle(), excerpt));
        }
        int adoptedThrough = prefixSize;
        for (var ref : adopted) {
            if (adoptedThrough == Integer.MAX_VALUE) {
                throw conflict("已采用的前文章序无效");
            }
            int next = adoptedThrough + 1;
            var actual = byOrdinal.getOrDefault(next, List.of());
            // 不再读全文判空：修订号相等即与采纳时一致（采纳时已验非空）
            if (ref == null || ref.ordinal() != next || actual.size() != 1
                    || !Objects.equals(actual.get(0).getId(), ref.draftId())
                    || !Objects.equals(actual.get(0).getContentRevision(), ref.contentRevision())) {
                throw conflict("已采用的前文正文版本冲突，第 " + next + " 章");
            }
            adoptedThrough = next;
        }
        final int officialThrough = adoptedThrough;
        var beyondIds = rows.stream().filter(row -> row.getNumber() > officialThrough)
                .map(CreateBook::getId).toList();
        if (!beyondIds.isEmpty()) {
            var beyondPlain = plainTextById(beyondIds);
            if (beyondIds.stream().anyMatch(id -> !ChapterText.isEmpty(beyondPlain.get(id)))) {
                throw conflict("候选范围内已有正文，请更新任务基线");
            }
        }
        var current = byOrdinal.getOrDefault(item.ordinal(), List.of());
        if (item.ordinal() > officialThrough && (item.placeholderId() == null ? !current.isEmpty()
                : current.size() != 1 || !item.placeholderId().equals(current.get(0).getId())
                || !Objects.equals(item.placeholderRevision(), current.get(0).getContentRevision()))) {
            throw conflict("确认版空占位章已变化");
        }
        return List.copyOf(verified);
    }

    /** 按 id 定点补取少量行的纯文本（投影查询不带 content 列时用；查不到的行在结果中缺省） */
    private Map<Long, String> plainTextById(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        var full = drafts.selectBatchIds(ids);
        if (full == null || full.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> result = new HashMap<>();
        for (var row : full) {
            result.put(row.getId(), ChapterText.plainText(row.getContent()));
        }
        return result;
    }

    /** 读取候选 */
    private List<PriorCandidate> readCandidates(BookChapterExecutionMapper.Item item, List<PriorDraft> previous) {
        int from = previous.size() + 1;
        if (from == item.ordinal()) {
            return List.of();
        }
        var candidates = storage.priorCandidates(item.runId(), from, item.ordinal() - 1);
        if (candidates.size() != item.ordinal() - from) {
            throw conflict("缺少有效的前序候选");
        }
        List<PriorCandidate> result = new ArrayList<>();
        for (var candidate : candidates) {
            if (candidate.ordinal() != from + result.size() || candidate.content().isBlank()) {
                throw conflict("前序候选内容或章序无效");
            }
            var row = storage.findSnapshot(candidate.snapshotId());
            if (row == null) {
                throw conflict("缺少前序候选输入快照");
            }
            var prior = decode(row, row.fingerprint(), item.runId(), UUID.fromString(candidate.chapterKey()),
                    item.bookId(), item.planId());
            if (prior.ordinal() != candidate.ordinal() || prior.planVersion() != item.planVersion()
                    || prior.priorDrafts().size() != previous.size()
                    || !prior.priorDrafts().stream().map(BookCreationContextService::draftVersion).toList()
                    .equals(previous.stream().map(BookCreationContextService::draftVersion).toList())
                    || !prior.priorCandidates().stream().map(PriorCandidate::id).toList()
                    .equals(result.stream().map(PriorCandidate::id).toList())) {
                throw conflict("前序候选依赖的已采用正文或候选已变化");
            }
            String excerpt = candidate.ordinal() >= item.ordinal() - SummaryTreeService.RECENT_CHAPTERS
                    ? BookContinuation.endOf(candidate.content()) : null;
            result.add(new PriorCandidate(candidate.id(), UUID.fromString(candidate.chapterKey()), candidate.ordinal(),
                    candidate.revision(), candidate.snapshotId(), excerpt,
                    candidate.continuity() == null ? null : JsonParser.parseString(candidate.continuity()),
                    prior.card().storyTime()));
        }
        return List.copyOf(result);
    }

    /** 草稿版本 */
    private static BookContinuationBaseline.DraftRef draftVersion(PriorDraft draft) {
        return new BookContinuationBaseline.DraftRef(draft.id(), draft.ordinal(), draft.revision());
    }

    /** 校验证据 */
    private List<Evidence> verifyEvidence(long bookId, RetrievalRouter.Retrieval recall,
                                          List<NovelWikiPage> pages, List<PriorDraft> previous) {
        var pagesById = pages.stream().collect(Collectors.toMap(NovelWikiPage::getId, Function.identity()));
        var verified = verifyChunks(bookId, recall.evidence(), pagesById);
        List<Evidence> selected = new ArrayList<>();
        // CHAPTER chunks cannot prove a content revision. Use the verified draft copy.
        if (!previous.isEmpty()) {
            var prior = previous.get(previous.size() - 1);
            selected.add(new Evidence("DRAFT", prior.id(), null, null, null, prior.ordinal(),
                    Long.toString(prior.revision()), prior.excerpt()));
        }
        var located = recall.locatedPageIds().stream().distinct().filter(pagesById::containsKey).toList();
        for (long id : located) {
            if (selected.size() >= EVIDENCE_LIMIT) {
                break;
            }
            var matching = verified.stream().filter(e -> Objects.equals(e.pageId(), id)).toList();
            if (!matching.isEmpty()) {
                selected.addAll(matching.stream().limit(EVIDENCE_LIMIT - selected.size()).toList());
            } else {
                var page = pagesById.get(id);
                chunking.chunk(page.getCanonical()).stream().findFirst().ifPresent(chunk ->
                        selected.add(new Evidence("WIKI", id, chunk.seq(), id, null, null,
                                Integer.toString(page.getVersion()), chunk.content())));
            }
        }
        selected.addAll(verified.stream().filter(e -> e.pageId() == null || !located.contains(e.pageId()))
                .limit(EVIDENCE_LIMIT - selected.size()).toList());
        return List.copyOf(selected);
    }

    /** 校验块 */
    private List<Evidence> verifyChunks(long bookId, List<RetrievalRouter.Evidence> recalled,
                                       Map<Long, NovelWikiPage> pagesById) {
        List<Evidence> verified = new ArrayList<>();
        var seen = new HashSet<Long>();
        for (var hit : recalled) {
            if (hit.chunkId() == null || !seen.add(hit.chunkId())) {
                continue;
            }
            var row = chunks.selectById(hit.chunkId());
            if (row == null || !Objects.equals(row.getBookId(), bookId) || !"READY".equals(row.getStatus())
                    || !Objects.equals(row.getContent(), hit.content()) || row.getContent() == null
                    || row.getContent().isBlank() || !Objects.equals(row.getChunkType(), hit.kind())
                    || row.getChapterNum() != null) {
                continue;
            }
            if ("SETTING".equals(row.getChunkType())) {
                var page = pagesById.get(row.getPageId());
                if (page != null && chunking.chunk(page.getCanonical()).stream().anyMatch(chunk ->
                        Objects.equals(row.getSeq(), chunk.seq()) && row.getContent().equals(chunk.content()))) {
                    verified.add(new Evidence("SETTING", row.getId(), row.getSeq(), page.getId(), row.getAnchorId(),
                            null, Integer.toString(page.getVersion()), row.getContent()));
                }
            } else if ("REFERENCE".equals(row.getChunkType()) && row.getSourceId() != null) {
                var source = sources.selectById(row.getSourceId());
                if (source != null && Objects.equals(source.getBookId(), bookId) && "READY".equals(source.getStatus())) {
                    String version = source.getId() + "/" + (source.getUpdatedAt() == null ? ""
                            : source.getUpdatedAt().getTime()) + "/" + Objects.toString(source.getChecksum(), "");
                    verified.add(new Evidence("REFERENCE", row.getId(), row.getSeq(), null, null, null,
                            version, row.getContent()));
                }
            }
        }
        return List.copyOf(verified);
    }

    /** 冲突 */
    public static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.CONFLICT_ERROR, message);
    }
}
