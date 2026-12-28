package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper;
import com.linpj.novel.create.module.creation.mapper.BookVolumeReviewMapper.Row;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewRequest;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.OrdinalRange;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ReviewDigest;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.bookcreation.model.BookReviewTaskParams;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewContent;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumeReviewInput;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewVo;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;

/**
 * L5 卷末审查：范围解析 → 冻结逐章输入（digest 落库）→ 确定性预检 + 模型审查 → 版本化报告。
 *
 * <p>报告仅咨询性：不阻断任务完成或采用（硬约束已在逐章连续性层拦截）。同范围输入指纹未变化时
 * 复用既有 DONE 报告，不重复调用模型；同一任务至多一条在途审查（服务检查 + DB 部分唯一索引兜底）。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookVolumeReviewService {

    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_REVIEW;
    /** MANUALSTATES集合 */
    private static final Set<String> MANUAL_STATES = Set.of("READY", "PAUSED", "NEEDS_ATTENTION", "WAITING_CONFIRMATION");
    /** ISSUEKINDS集合 */
    private static final Set<String> ISSUE_KINDS = Set.of("CONFLICT", "FORESHADOW", "CHARACTER_ARC",
            "TIMELINE", "PLAN_DEVIATION", "OTHER");
    /** SEVERITIES集合 */
    private static final Set<String> SEVERITIES = Set.of("BLOCKING", "WARNING", "INFO");
    /** WORDDEVIATIONLIMIT */
    private static final double WORD_DEVIATION_LIMIT = 0.30;

    /** 评审 */
    private final BookVolumeReviewMapper reviews;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 计划 */
    private final BookPlanMapper plans;
    /** 草稿 */
    private final CreateBookMapper drafts;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 唤醒 */
    private final BookRunWakeup wakeup;

    public BookVolumeReviewService(BookVolumeReviewMapper reviews, BookCreationRunMapper runs,
                                   BookPlanMapper plans, CreateBookMapper drafts,
                                   BookCreationExecution executions, BookRunWakeup wakeup) {
        this.reviews = reviews;
        this.runs = runs;
        this.plans = plans;
        this.drafts = drafts;
        this.executions = executions;
        this.wakeup = wakeup;
    }

    /** 发起时冻结的逐章输入：正文副本（候选不可变、已采用正文按版本冻结）、章节卡摘要与连续性 State。 */
    public record ChapterInput(int ordinal, Long candidateId, Integer candidateRevision, Long adoptedDraftId,
                        Long adoptedRevision, int targetWords, int actualWords, String title, String objective,
                        String plotTurn, String storyTime, String text, String stateJson) {}

    record Scope(UUID volumeKey, int start, int end, boolean scopeComplete) {}

    /** 创建结果记录类 */
    public record CreateResult(BookVolumeReviewVo review, Long executionTaskId, boolean reused) {}

    /** 创建手动 */
    @Transactional
    public CreateResult createManual(long bookId, long runId, BookVolumeReviewRequest request) {
        var run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        }
        if (!MANUAL_STATES.contains(run.status())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "当前任务状态不可发起卷末审查");
        }
        var scope = resolveScope(run, request);
        return create0(run, scope, "AUTHOR", null);
    }

    /** 创建导演 */
    @Transactional(propagation = Propagation.MANDATORY)
    public CreateResult createForDirector(Run run, OrdinalRange range, String actionId) {
        var scope = scopeOf(run, range.start(), range.end());
        return create0(run, scope, "DIRECTOR", actionId);
    }

    /** 解析作用域 */
    private Scope resolveScope(Run run, BookVolumeReviewRequest request) {
        if (request == null) {
            return scopeOf(run, run.startOrdinal(), run.endOrdinal());
        }
        if (request.volumeKey() != null) {
            var volume = plans.listVolumes(run.planId()).stream()
                    .filter(item -> request.volumeKey().toString().equals(item.volumeKey()))
                    .findFirst().orElse(null);
            if (volume == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "分卷不存在");
            }
            if (volume.startOrdinal() > volume.endOrdinal()) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "分卷范围无效");
            }
            // 整卷审查可跨 run：范围不要求落在当前任务内，逐章选版见 assemble。
            return new Scope(UUID.fromString(volume.volumeKey()), volume.startOrdinal(), volume.endOrdinal(), true);
        }
        if (request.startOrdinal() != null || request.endOrdinal() != null) {
            if (request.startOrdinal() == null || request.endOrdinal() == null) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "审查起止章序必须成对提供");
            }
            return scopeOf(run, request.startOrdinal(), request.endOrdinal());
        }
        return scopeOf(run, run.startOrdinal(), run.endOrdinal());
    }

    /** 作用域 */
    private Scope scopeOf(Run run, int start, int end) {
        var volume = plans.listVolumes(run.planId()).stream()
                .filter(item -> start >= item.startOrdinal() && end <= item.endOrdinal())
                .findFirst().orElse(null);
        return scopeOf(run, start, end, volume);
    }

    /** 作用域 */
    private Scope scopeOf(Run run, int start, int end, BookPlanMapper.Volume volume) {
        if (start < run.startOrdinal() || end > run.endOrdinal() || start > end) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "审查范围必须在本次任务范围内");
        }
        boolean complete = volume != null && volume.startOrdinal() == start && volume.endOrdinal() == end;
        UUID key = volume == null ? null : UUID.fromString(volume.volumeKey());
        return new Scope(key, start, end, complete);
    }

    /** 创建0 */
    private CreateResult create0(Run run, Scope scope, String initiator, String actionId) {
        if (reviews.findGenerating(run.id()) != null) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "已有卷末审查正在生成");
        }
        var digest = assemble(run, scope);
        String fingerprint = fingerprint(digest);
        var existing = reviews.findDoneByFingerprint(run.id(), scope.start(), scope.end(), fingerprint);
        if (existing != null) {
            return new CreateResult(toVo(existing), null, true);
        }
        int version = Objects.requireNonNullElse(reviews.maxVersion(run.id(), scope.start(), scope.end()), 0) + 1;
        Long reviewId = reviews.insert(new BookVolumeReviewMapper.NewReview(run.bookId(), run.id(), run.planId(),
                scope.volumeKey(), scope.start(), scope.end(), scope.scopeComplete(), initiator, actionId,
                version, fingerprint, JsonUtil.toJson(digest)));
        if (reviewId == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "卷末审查登记失败");
        }
        long taskId = executions.enqueue(run.planId(), run.id(), KIND, CreationMode.STANDARD,
                "book-review:" + reviewId, new BookReviewTaskParams(reviewId, run.id(), scope.start(), scope.end()));
        requireWrite(reviews.bindTask(reviewId, taskId));
        return new CreateResult(toVo(reviews.findById(reviewId)), taskId, false);
    }

    /**
     * 冻结逐章输入：当前 run 的候选优先，跨 run 章节回退到已采用正文（按内容版本冻结）。
     * 每章必须至少有一种可审查正文。
     */
    private List<ChapterInput> assemble(Run run, Scope scope) {
        var items = new HashMap<Integer, BookCreationRunMapper.Chapter>();
        for (var item : runs.chapters(run.id())) {
            items.put(item.ordinal(), item);
        }
        var result = new ArrayList<ChapterInput>();
        for (int ordinal = scope.start(); ordinal <= scope.end(); ordinal++) {
            var item = items.get(ordinal);
            String cardJson = reviews.cardJson(run.planId(), ordinal);
            if (cardJson == null) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "缺少章节卡（第 " + ordinal + " 章）");
            }
            var card = JsonUtil.fromJson(cardJson, ChapterCard.class);
            var draft = drafts.selectOne(new LambdaQueryWrapper<CreateBook>()
                    .eq(CreateBook::getBookId, run.bookId()).eq(CreateBook::getNumber, ordinal), false);
            if (item == null && draft == null) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "审查范围包含尚未生成的章节（第 " + ordinal + " 章）");
            }
            Long candidateId = item == null ? null : item.candidateId();
            Integer candidateRevision = null;
            if (candidateId != null) {
                var candidate = runs.candidate(run.id(), item.chapterKey());
                candidateRevision = candidate == null ? null : candidate.revision();
            }
            Long adoptedDraftId = draft == null ? null : draft.getId();
            Long adoptedRevision = draft == null ? null : draft.getContentRevision();
            String text = item == null ? null : item.content();
            if ((text == null || ChapterText.isEmpty(text)) && draft != null) {
                text = ChapterText.plainText(draft.getContent());
            }
            if (text == null || ChapterText.isEmpty(text)) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "审查范围包含尚未生成的章节（第 " + ordinal + " 章）");
            }
            String stateJson = null;
            if (candidateId != null) {
                var continuity = reviews.continuityOf(candidateId);
                stateJson = continuity == null ? null : continuity.state();
            }
            int target = card.targetWords() != null && card.targetWords() > 0 ? card.targetWords()
                    : item == null ? 0 : item.targetWords();
            result.add(new ChapterInput(ordinal, candidateId, candidateRevision, adoptedDraftId, adoptedRevision,
                    target, ChapterText.countWords(text), card.title(), card.objective(), card.plotTurn(),
                    card.storyTime(), text, stateJson));
        }
        return List.copyOf(result);
    }

    /** 指纹 */
    private static String fingerprint(List<ChapterInput> digest) {
        record FingerprintPart(int ordinal, Long candidateId, Integer candidateRevision,
                               Long adoptedDraftId, Long adoptedRevision, String stateJson) {}
        var parts = digest.stream().map(ch -> new FingerprintPart(ch.ordinal(), ch.candidateId(),
                ch.candidateRevision(), ch.adoptedDraftId(), ch.adoptedRevision(), ch.stateJson())).toList();
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(parts));
    }

    /** 审查完成：合并确定性预检与模型问题、校验引文、落报告；同事务唤醒父任务。 */
    @Transactional
    public void finish(BookExecutionClaim claim, long reviewId, VolumeReviewContent content) {
        var row = reviews.lockById(reviewId);
        if (row == null || !"GENERATING".equals(row.status())
                || row.executionTaskId() == null || row.executionTaskId() != claim.taskId()) {
            throw new BookLeaseLost();
        }
        var digest = parseDigest(row);
        var deterministic = deterministicIssues(row, digest);
        var model = validateModelIssues(row, digest, content);
        int blocking = countSeverity(deterministic, model, "BLOCKING");
        int warning = countSeverity(deterministic, model, "WARNING");
        int info = countSeverity(deterministic, model, "INFO");
        var report = new BookVolumeReviewVo.Report(content == null ? null : content.summary(),
                deterministic, model, blocking, warning, info);
        requireWrite(reviews.finish(reviewId, JsonUtil.toJson(report)));
        executions.complete(claim.taskId(), KIND, claim.generation(), report);
        runs.bumpBlackboard(row.runId());
        wakeup.afterChild(row.runId(), claim.taskId());
    }

    /** 失败 */
    @Transactional
    public void fail(BookExecutionClaim claim, long reviewId, String code, String reason) {
        var row = reviews.findById(reviewId);
        if (row == null || !"GENERATING".equals(row.status())) {
            return;
        }
        if (executions.fail(claim.taskId(), KIND, claim.generation(), reason, code)) {
            requireWrite(reviews.failReview(reviewId, code, reason));
            wakeup.afterChild(row.runId(), claim.taskId());
        }
    }

    /** 供 worker 组装模型输入：按审查行冻结的 digest 生成摘要包。 */
    public VolumeReviewInput reviewInput(long reviewId) {
        var row = reviews.findById(reviewId);
        if (row == null) {
            throw new BookLeaseLost();
        }
        var digest = parseDigest(row);
        var deterministic = deterministicIssues(row, digest);
        var hints = deterministic.stream()
                .map(issue -> "第" + issue.chapterOrdinal() + "章[" + issue.kind() + "]" + issue.description())
                .toList();
        var chapters = digest.stream().map(ch -> {
            var state = parseState(ch.stateJson());
            List<VolumeReviewInput.Fact> facts = state == null ? List.of() : state.facts().stream()
                    .map(f -> new VolumeReviewInput.Fact(f.kind(), f.subject(), truncate(f.detail(), 200))).toList();
            return new VolumeReviewInput.ChapterDigest(ch.ordinal(), ch.title(), ch.objective(), ch.plotTurn(),
                    ch.targetWords(), ch.actualWords(),
                    ch.storyTime() != null ? ch.storyTime() : state == null ? null : state.storyTime(),
                    state == null ? null : truncate(state.summary(), 500), facts);
        }).toList();
        return new VolumeReviewInput(row.startOrdinal(), row.endOrdinal(), row.scopeComplete(), chapters, hints);
    }

    /** 加载Generating */
    public Row loadGenerating(long reviewId) {
        var row = reviews.findById(reviewId);
        if (row == null || !"GENERATING".equals(row.status())) {
            throw new BookLeaseLost();
        }
        return row;
    }

    /** 判断是否拥有Live评审 */
    public boolean hasLiveReview(long runId) {
        return reviews.findGenerating(runId) != null;
    }

    /** 导演评审已结算 */
    public boolean directorReviewSettled(long runId) {
        return reviews.countDirectorSettled(runId) > 0;
    }

    /** 最新 */
    public BookVolumeReviewVo latest(long runId) {
        var rows = reviews.listByRun(runId, 1);
        return rows.isEmpty() ? null : toVo(rows.get(0));
    }

    /** 列出 */
    public List<BookVolumeReviewVo> list(long runId, int limit) {
        return reviews.listByRun(runId, Math.max(1, Math.min(limit, 50))).stream().map(this::toVo).toList();
    }

    /** 最新概要 */
    public ReviewDigest latestDigest(long runId) {
        var rows = reviews.listByRun(runId, 1);
        if (rows.isEmpty()) {
            return null;
        }
        var row = rows.get(0);
        int blocking = 0, warning = 0, info = 0;
        if ("DONE".equals(row.status()) && row.report() != null) {
            var report = JsonUtil.fromJson(row.report(), BookVolumeReviewVo.Report.class);
            if (report != null) {
                blocking = report.blockingCount();
                warning = report.warningCount();
                info = report.infoCount();
            }
        }
        return new ReviewDigest(row.status(), row.startOrdinal(), row.endOrdinal(), blocking, warning, info,
                row.inputFingerprint());
    }

    /** 转换为VO */
    public BookVolumeReviewVo toVo(Row row) {
        BookVolumeReviewVo.Report report = row.report() == null ? null
                : JsonUtil.fromJson(row.report(), BookVolumeReviewVo.Report.class);
        return new BookVolumeReviewVo(row.id(), row.bookId(), row.runId(), row.planId(), row.volumeKey(),
                row.startOrdinal(), row.endOrdinal(), row.scopeComplete(), row.initiator(), row.status(),
                row.version(), row.failureCode(), row.failureReason(), report, row.createdAt(), row.updatedAt());
    }

    // ---------- 确定性预检与模型结果校验 ----------

    /** deterministic问题 */
    public static List<BookVolumeReviewVo.Issue> deterministicIssues(Row row, List<ChapterInput> digest) {
        var issues = new ArrayList<BookVolumeReviewVo.Issue>();
        Map<String, Integer> openForeshadows = new LinkedHashMap<>();
        String previousTime = null;
        int previousOrdinal = 0;
        for (var chapter : digest) {
            if (chapter.candidateId() == null && chapter.adoptedDraftId() == null) {
                // 理论上创建时已拦截；此处保留防 digest 数据漂移
                continue;
            }
            if (chapter.targetWords() > 0 && chapter.actualWords() > 0) {
                double deviation = Math.abs((double) chapter.actualWords() - chapter.targetWords()) / chapter.targetWords();
                if (deviation > WORD_DEVIATION_LIMIT) {
                    issues.add(issue("DETERMINISTIC", "PLAN_DEVIATION", "WARNING", chapter, null,
                            "字数偏差 %.0f%%：实际 %d 字，目标 %d 字".formatted(deviation * 100,
                                    chapter.actualWords(), chapter.targetWords())));
                }
            }
            var state = parseState(chapter.stateJson());
            if (state == null) {
                issues.add(issue("DETERMINISTIC", "CONTINUITY_MISSING", "INFO", chapter, null,
                        "缺少连续性状态，仅按正文与章节卡审查"));
            } else {
                for (var fact : state.facts()) {
                    String subject = fact.subject() == null ? "" : fact.subject().strip();
                    if (subject.isEmpty()) {
                        continue;
                    }
                    switch (fact.kind()) {
                        case "FORESHADOW_OPEN" -> openForeshadows.putIfAbsent(subject, chapter.ordinal());
                        case "FORESHADOW_RESOLVED" -> openForeshadows.remove(subject);
                        default -> { }
                    }
                }
            }
            String storyTime = chapter.storyTime() != null ? chapter.storyTime()
                    : state == null ? null : state.storyTime();
            if (storyTime != null && previousTime != null) {
                var previousPosition = BookContinuity.storyPosition(storyTime, previousTime);
                var currentPosition = BookContinuity.storyPosition(previousTime, storyTime);
                if (previousPosition != null && currentPosition != null && previousPosition > currentPosition) {
                    issues.add(issue("DETERMINISTIC", "TIMELINE", "INFO", chapter, List.of(previousOrdinal),
                            "故事时间疑似倒挂：第 " + previousOrdinal + " 章为「" + previousTime
                                    + "」，本章为「" + storyTime + "」"));
                }
            }
            if (storyTime != null) {
                previousTime = storyTime;
                previousOrdinal = chapter.ordinal();
            }
        }
        for (var entry : openForeshadows.entrySet()) {
            var openChapter = digest.stream().filter(ch -> ch.ordinal() == entry.getValue()).findFirst().orElse(null);
            if (openChapter != null) {
                issues.add(issue("DETERMINISTIC", "FORESHADOW", row.scopeComplete() ? "WARNING" : "INFO", openChapter,
                        null, "伏笔「" + entry.getKey() + "」未在本审查范围内回收"
                                + (row.scopeComplete() ? "" : "（范围未覆盖全卷，可能在后续卷回收）")));
            }
        }
        return issues;
    }

    /** 校验模型问题 */
    static List<BookVolumeReviewVo.Issue> validateModelIssues(Row row, List<ChapterInput> digest,
                                                               VolumeReviewContent content) {
        if (content == null || content.issues() == null) {
            return List.of();
        }
        Map<Integer, ChapterInput> byOrdinal = new HashMap<>();
        for (var chapter : digest) {
            byOrdinal.put(chapter.ordinal(), chapter);
        }
        var result = new ArrayList<BookVolumeReviewVo.Issue>();
        for (var model : content.issues()) {
            if (model == null || model.chapterOrdinal() == null) {
                continue;
            }
            var chapter = byOrdinal.get(model.chapterOrdinal());
            if (chapter == null) {
                continue;
            }
            String kind = model.kind() != null && ISSUE_KINDS.contains(model.kind()) ? model.kind() : "OTHER";
            String severity = model.severity() != null && SEVERITIES.contains(model.severity())
                    ? model.severity() : "WARNING";
            List<Integer> related = model.relatedOrdinals() == null ? List.of() : model.relatedOrdinals().stream()
                    .filter(ordinal -> ordinal != null && byOrdinal.containsKey(ordinal)
                            && ordinal != chapter.ordinal()).distinct().toList();
            String quote = model.quote() == null ? null : model.quote().strip();
            boolean verified = quote != null && !quote.isEmpty()
                    && normalizeSpaces(chapter.text()).contains(normalizeSpaces(quote));
            if (!verified && "BLOCKING".equals(severity)) {
                severity = "WARNING";
            }
            result.add(new BookVolumeReviewVo.Issue("MODEL", kind, severity, chapter.ordinal(), related,
                    chapter.candidateId(), chapter.candidateRevision(), quote == null || quote.isEmpty() ? null : quote,
                    verified, model.description() == null ? "" : model.description().strip()));
        }
        return result;
    }

    /** 问题 */
    private static BookVolumeReviewVo.Issue issue(String source, String kind, String severity, ChapterInput chapter,
                                                    List<Integer> related, String description) {
        return new BookVolumeReviewVo.Issue(source, kind, severity, chapter.ordinal(),
                related == null ? List.of() : related, chapter.candidateId(), chapter.candidateRevision(),
                null, false, description);
    }

    /** 数量Severity */
    private static int countSeverity(List<BookVolumeReviewVo.Issue> a, List<BookVolumeReviewVo.Issue> b, String severity) {
        return (int) (a.stream().filter(i -> severity.equals(i.severity())).count()
                + b.stream().filter(i -> severity.equals(i.severity())).count());
    }

    /** 解析概要 */
    private static List<ChapterInput> parseDigest(Row row) {
        return JsonUtil.fromJson(row.inputDigest(), new TypeToken<List<ChapterInput>>() {}.getType());
    }

    /** 解析状态 */
    static BookContinuity.State parseState(String stateJson) {
        if (stateJson == null || stateJson.isBlank()) {
            return null;
        }
        try {
            var state = JsonUtil.fromJson(stateJson, BookContinuity.State.class);
            return state != null && state.schemaVersion() == 1 ? state : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 规范化Spaces */
    private static String normalizeSpaces(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }

    /** 截断 */
    private static String truncate(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        return text.substring(0, limit);
    }
}
