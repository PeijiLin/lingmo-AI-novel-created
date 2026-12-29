package com.linpj.novel.create.module.creation.bookcreation.run;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.creation.mapper.BookContinuityMapper.Current;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.Transition;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanRow;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.ExtractionRetry;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.ChapterRetry;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.RetryMode;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pojo.BookCreationDirectorDecisionVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Type;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuation;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookPendingService;

/** 书籍创建运行服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationRunService {
    private static final Logger log = LoggerFactory.getLogger(BookCreationRunService.class);
    /** 默认单次生成章数；可由 novel.book-creation.max-chapters-per-run 覆盖（1–30）。 */
    private static final int DEFAULT_MAX_CHAPTERS = 12;
    /** 最大值章节运行 */
    private int maxChaptersPerRun = DEFAULT_MAX_CHAPTERS;
    /** MAXKEYLENGTH */
    private static final int MAX_KEY_LENGTH = 128;
    /** TRIAL */
    private static final String TRIAL = "TRIAL";
    /** EVIDENCEIDS列表 */
    private static final Type EVIDENCE_IDS = new TypeToken<List<Long>>() {}.getType();
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 计划 */
    private final BookPlanMapper plans;
    /** 草稿 */
    private final CreateBookMapper drafts;
    /** 策略 */
    private final BookCreationPolicyResolver policies;
    /** 输入 */
    private final BookCreationContextService inputs;
    /** 推进器 */
    private final BookRunAdvancer advancer;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 使用量 */
    private final BookModelCallMapper usage;
    /** 连续性 */
    private final BookContinuityService continuity;
    /** 修订号 */
    private final BookRunRevisionService revisions;
    /** 决策 */
    private final BookDirectorDecisionMapper decisions;
    /** 待处理 */
    private final BookPendingService pending;
    /** 结算 */
    private final BookSettlementMapper settlements;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时不发布） */
    private BookRunEventPublisher eventPublisher;

    public BookCreationRunService(BookCreationRunMapper runs, BookPlanMapper plans, CreateBookMapper drafts,
                                  BookCreationPolicyResolver policies, BookCreationContextService inputs,
                                  BookRunAdvancer advancer, BookRunWakeup wakeup, BookModelCallMapper usage,
                                  BookContinuityService continuity, BookRunRevisionService revisions,
                                  BookDirectorDecisionMapper decisions, BookPendingService pending,
                                  BookSettlementMapper settlements) {
        this.runs = runs;
        this.plans = plans;
        this.drafts = drafts;
        this.policies = policies;
        this.inputs = inputs;
        this.advancer = advancer;
        this.wakeup = wakeup;
        this.usage = usage;
        this.continuity = continuity;
        this.revisions = revisions;
        this.decisions = decisions;
        this.pending = pending;
        this.settlements = settlements;
    }

    /** 单次生成章数上限：默认 12，配置范围 1–30。 */
    @Value("${novel.book-creation.max-chapters-per-run:12}")
    void setMaxChaptersPerRun(int value) {
        this.maxChaptersPerRun = Math.max(1, Math.min(30, value));
    }

    @Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    int maxChaptersPerRun() {
        return maxChaptersPerRun;
    }

    /** 创建 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookCreationRunVo.Summary create(long bookId, BookCreationRunRequest request) {
        if (request == null || request.planId() <= 0 || request.idempotencyKey() == null
                || request.idempotencyKey().isBlank() || request.idempotencyKey().strip().length() > MAX_KEY_LENGTH
                || (request.expectedPlanVersion() != null && request.expectedPlanVersion() <= 0)
                || (request.sourceRunId() != null && request.sourceRunId() <= 0)
                || (request.expectedSourceVersion() != null
                    && (request.sourceRunId() == null || request.expectedSourceVersion() <= 0))) {
            throw invalid("整书创建参数无效");
        }
        var executionMode = BookExecutionMode.fromRequest(request.executionMode());
        var mode = Objects.requireNonNullElse(request.mode(), CreationMode.STANDARD);
        boolean trial = !Boolean.FALSE.equals(request.trialEnabled());
        String key = request.idempotencyKey().strip();
        var command = new BookCreationRunRequest(request.planId(), request.expectedPlanVersion(), executionMode.name(), mode,
                request.startOrdinal(), request.endOrdinal(), trial, key, request.sourceRunId(), request.expectedSourceVersion());
        String fingerprint = fingerprint(command);

        if (plans.lockBook(bookId) == null) {
            throw missing("作品不存在");
        }
        Run previous = runs.findByKey(bookId, key);
        if (previous != null) {
            if (!fingerprint.equals(previous.commandFingerprint())) {
                throw conflict("整书创建幂等键已用于不同参数");
            }
            return summary(previous);
        }
        var policy = policies.resolveForNewRun(executionMode, mode);
        if (mode != CreationMode.STANDARD) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "当前整书调度仅支持 STANDARD 质量档");
        }
        Run source = lockSource(bookId, command);
        if (source == null) {
            if (runs.hasActiveRun(bookId)) {
                throw conflict("该作品已有活跃的整书任务");
            }
            validateSource(bookId, command);
        }
        var plan = plans.lock(bookId, command.planId());
        if (plan == null) {
            throw missing("作品规划不存在");
        }
        if (!"CONFIRMED".equals(plan.status()) || (command.expectedPlanVersion() != null
                && command.expectedPlanVersion() != plan.version())) {
            throw conflict("整书任务需要当前的确认版规划");
        }
        var confirmed = JsonUtil.fromJson(plan.continuation(), BookContinuationBaseline.class);
        var baseline = currentBaseline(bookId, confirmed);
        int start = baseline.startOrdinal();
        if (command.startOrdinal() != null && command.startOrdinal() != start) {
            throw conflict("起点必须是正文前缀之后的第一章");
        }
        int end = resolveEnd(start, command.endOrdinal(), runs.lastOrdinal(plan.id()), maxChaptersPerRun);
        if (source != null) {
            revisions.seal(source);
        }
        var row = new BookCreationRunMapper.NewRun(bookId, plan.id(), command.sourceRunId(), executionMode.name(), mode.name(),
                start, end, JsonUtil.toJson(baseline), BookCreationPolicyResolver.withExecutionPolicy(null, policy).toString(),
                trial, key, fingerprint);
        Long runId = runs.insert(row);
        if (runId == null) {
            throw conflict("整书任务已创建或该作品已有活跃任务");
        }
        requireCount(runs.insertChapters(runId, plan.id(), start, end), end - start + 1);
        if (source != null) {
            revisions.completeSwitch(source, runId, plan.id(), start, end, trial);
        }
        wakeup.afterTransition(runId, 1L);
        publishRunStatus(runId, "QUEUED", null);
        return summary(requireRun(bookId, runId));
    }

    /** 锁定来源 */
    private Run lockSource(long bookId, BookCreationRunRequest request) {
        if (request.expectedSourceVersion() == null) {
            return null;
        }
        var source = runs.lockOwned(bookId, request.sourceRunId());
        if (source == null) {
            throw missing("来源整书任务不存在");
        }
        if (source.version() != request.expectedSourceVersion() || source.successorRunId() != null) {
            throw conflict("来源整书任务版本已变化或已有后继");
        }
        return source;
    }

    /** 当前基线 */
    private BookContinuationBaseline currentBaseline(long bookId, BookContinuationBaseline confirmed) {
        if (confirmed == null || confirmed.prefix() == null
                || confirmed.startOrdinal() != confirmed.prefix().size() + 1) {
            throw conflict("确认规划缺少有效的正文基线");
        }
        var actual = BookContinuation.inspect(drafts.selectList(new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId).orderByAsc(CreateBook::getNumber)), maxChaptersPerRun).baseline();
        if (actual.prefix().size() < confirmed.prefix().size()
                || !actual.prefix().subList(0, confirmed.prefix().size()).equals(confirmed.prefix())) {
            throw conflict("确认规划绑定的续写前文已变化");
        }
        return actual;
    }

    /** 校验来源 */
    private void validateSource(long bookId, BookCreationRunRequest request) {
        if (request.sourceRunId() == null) {
            return;
        }
        var source = requireRun(bookId, request.sourceRunId());
        if (!List.of("READY", "CANCELLED").contains(source.status()) || source.planId() != request.planId()
                || "SUPERSEDED".equals(source.closeReason())
                || !source.executionMode().equals(request.executionMode()) || !source.qualityMode().equals(request.mode().name())) {
            throw conflict("来源任务须已结束，且使用同一确认规划和执行策略");
        }
    }

    /** 解析结束 */
    static int resolveEnd(int start, Integer requestedEnd, Integer last) {
        return resolveEnd(start, requestedEnd, last, DEFAULT_MAX_CHAPTERS);
    }

    /** 解析结束 */
    static int resolveEnd(int start, Integer requestedEnd, Integer last, int maxChapters) {
        if (last == null || last < start) {
            throw conflict("确认规划中没有可生成的后续章节");
        }
        int limit = (int) Math.min(last, (long) start + maxChapters - 1);
        int end = requestedEnd == null ? limit : requestedEnd;
        if (end < start || end > limit) {
            throw invalid("生成结束章必须在本次确认规划范围内，单次最多生成 " + maxChapters + " 章");
        }
        return end;
    }

    /** 列出 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<BookCreationRunVo.Summary> list(long bookId, int limit) {
        if (limit < 1 || limit > 100) {
            throw invalid("整书任务列表数量必须在 1 到 100 之间");
        }
        return runs.list(bookId, limit).stream().map(this::summary).toList();
    }

    /** 决策 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<BookCreationDirectorDecisionVo> decisions(long bookId, long runId, int limit) {
        if (limit < 1 || limit > 100) {
            throw invalid("导演决策列表数量必须在 1 到 100 之间");
        }
        requireRun(bookId, runId);
        return decisions.listByRun(runId, limit).stream().map(BookCreationRunService::decisionView).toList();
    }

    /** 决策视图 */
    private static BookCreationDirectorDecisionVo decisionView(Row row) {
        List<Long> evidence;
        try {
            evidence = JsonUtil.fromJson(row.evidenceIds(), EVIDENCE_IDS);
        } catch (RuntimeException e) {
            evidence = List.of();
        }
        return new BookCreationDirectorDecisionVo(row.id(), row.roundNo(), row.action(), row.targetChapterKey(),
                row.targetRangeStart(), row.targetRangeEnd(), row.candidateRevision(), row.reason(),
                evidence == null ? List.of() : List.copyOf(evidence), row.status(), row.childTaskId(),
                row.usageInputTokens(), row.usageOutputTokens(), row.usageTotalTokens(), row.detail(),
                row.createdAt());
    }

    /** 获取 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BookCreationRunVo get(long bookId, long runId) {
        Run run = requireRun(bookId, runId);
        var cost = usage.runUsage(runId);
        var waits = usage.runWaits(runId).stream()
                .collect(Collectors.toMap(BookModelCallMapper.TaskWait::taskId, Function.identity()));
        var continuityRows = continuity.chapters(runId);
        var byCandidate = (continuityRows == null ? List.<Current>of() : continuityRows).stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(Current::id, Function.identity(), (first, ignored) -> first));
        var reviewRows = runs.candidateReviews(runId);
        var reviewsByCandidate = new HashMap<Long, String>();
        if (reviewRows != null) {
            for (var row : reviewRows) {
                if (row != null && row.review() != null) {
                    reviewsByCandidate.putIfAbsent(row.candidateId(), row.review());
                }
            }
        }
        var adopted = inputs.adoptedDrafts(runId, run.endOrdinal()).stream().filter(d -> d.draftId() > 0)
                .collect(Collectors.toMap(BookContinuationBaseline.DraftRef::ordinal, Function.identity()));
        var chapters = runs.chapters(runId).stream().map(ch -> {
            var wait = ch.taskId() == null ? null : waits.get(ch.taskId());
            var extraction = ch.candidateId() == null ? null : byCandidate.get(ch.candidateId());
            String status = wait != null && wait.retryAt() != null && "RUNNING".equals(ch.status())
                    ? "RETRY_WAIT" : ch.status();
            boolean selected = List.of("READY", "ADOPTED").contains(ch.status());
            boolean extracting = "READY".equals(ch.status()) && !ch.continuityReady() && extraction != null;
            var adoptedDraft = adopted.get(ch.ordinal());
            if (extracting) {
                if ("COMPLETED".equals(extraction.extractionStatus()) || "FAILED".equals(extraction.extractionStatus())) {
                    status = "NEEDS_ATTENTION";
                } else {
                    status = extraction.retryAt() != null ? "RETRY_WAIT" : "CHECKING_CONTINUITY";
                }
            }
            // L6：提档质量档（章节卡）与本章尝试已结算费用独立展示。
            String qualityMode = null;
            try {
                var cardJson = plans.cardJson(run.planId(), ch.ordinal());
                if (cardJson != null) {
                    var quality = JsonUtil.fromJson(cardJson,
                            com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard.class).qualityMode();
                    qualityMode = quality == null ? null : quality.name();
                }
            } catch (RuntimeException ignored) {
                qualityMode = null;
            }
            long tokensUsed = ch.taskId() == null ? 0L : usage.usageByTask(ch.taskId());
            Integer pendingContinuityCount = selected && ch.candidateId() != null
                    ? countPendingContinuity(extraction) : null;
            Integer highReviewIssueCount = selected && ch.candidateId() != null
                    ? countHighReviewIssues(reviewsByCandidate.get(ch.candidateId())) : null;
            return new BookCreationRunVo.Chapter(UUID.fromString(ch.chapterKey()), ch.ordinal(), status, ch.attempt(),
                    ch.taskId(), selected ? ch.candidateId() : null, ch.continuityReady(),
                    ch.targetWords(), selected ? ChapterText.countWords(ch.content()) : 0,
                    extracting ? extraction.failureCode() : wait == null ? null : wait.failureCode(),
                    extracting ? extraction.extractionError() : wait == null ? null : wait.reason(),
                    extracting ? extraction.retryAt() : wait == null ? null : wait.retryAt(),
                    adoptedDraft == null ? null : adoptedDraft.draftId(),
                    adoptedDraft == null ? null : adoptedDraft.contentRevision(),
                    qualityMode, tokensUsed, ch.currentStage(),
                    pendingContinuityCount, highReviewIssueCount);
        }).toList();
        var warningRow = settlements == null ? null : settlements.ragWarning(run.bookId());
        var ragWarning = warningRow == null ? null
                : new BookCreationRunVo.RagWarning(warningRow.code(), warningRow.message(), warningRow.at());
        return new BookCreationRunVo(summary(run), chapters, cost.used(),
                new BookCreationRunVo.Usage(cost.used(), cost.reserved(), cost.uncertain()),
                pending.pending(runId), ragWarning);
    }

    /** 批量汇总指定 run 下未通过且未裁定的连续性问题（按章序升序返回，不含正文）。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<BookCreationRunVo.PendingIssue> listPendingIssues(long bookId, long runId) {
        requireRun(bookId, runId);
        var chapterRows = runs.chapters(runId);
        Map<String, Integer> ordinalByKey = new HashMap<>();
        if (chapterRows != null) {
            for (var ch : chapterRows) {
                if (ch != null && ch.chapterKey() != null) {
                    ordinalByKey.putIfAbsent(ch.chapterKey(), ch.ordinal());
                }
            }
        }
        var continuityRows = continuity.chapters(runId);
        if (continuityRows == null || continuityRows.isEmpty()) {
            return List.of();
        }
        var issues = new ArrayList<BookCreationRunVo.PendingIssue>();
        for (var candidate : continuityRows) {
            if (candidate == null || candidate.report() == null || candidate.report().isBlank()) {
                continue;
            }
            Integer ordinal = ordinalByKey.get(candidate.chapterKey());
            if (ordinal == null) {
                continue;
            }
            UUID chapterKey;
            try {
                chapterKey = UUID.fromString(candidate.chapterKey());
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            BookContinuity.Report report = parseContinuityReport(candidate.report());
            if (report == null || report.checks() == null) {
                continue;
            }
            for (var check : report.checks()) {
                if (check == null || check.verdict() == BookContinuity.Verdict.PASS || check.adjudicated()) {
                    continue;
                }
                issues.add(new BookCreationRunVo.PendingIssue(
                        ordinal,
                        chapterKey,
                        candidate.id(),
                        candidate.revision(),
                        check.checkId(),
                        check.kind() == null ? null : check.kind().name(),
                        check.description(),
                        check.verdict() == null ? null : check.verdict().name(),
                        check.reason()
                ));
            }
        }
        issues.sort(Comparator.comparingInt(BookCreationRunVo.PendingIssue::chapterOrdinal));
        return List.copyOf(issues);
    }

    /** 候选 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BookCreationRunVo.Candidate candidate(long bookId, long runId, UUID chapterKey) {
        Run run = requireRun(bookId, runId);
        var candidate = runs.candidate(runId, chapterKey.toString());
        if (candidate == null || ChapterText.isEmpty(candidate.content())) {
            throw missing("章节候选稿尚未就绪");
        }
        var snapshot = inputs.load(candidate.snapshotId(), candidate.fingerprint(), runId, chapterKey, bookId, run.planId());
        var task = continuity.current(runId, chapterKey.toString());
        BookCreationRunVo.Continuity details = null;
        if (task != null && task.id() == candidate.id()) {
            var report = JsonUtil.fromJson(task.report(), BookContinuity.Report.class);
            String state = report != null ? (report.passed() ? "PASSED" : "BLOCKED")
                    : task.retryAt() != null ? "RETRY_WAIT" : Objects.requireNonNullElse(task.extractionStatus(), "PENDING");
            details = new BookCreationRunVo.Continuity(task.extractionTaskId(), state, task.failureCode(),
                    task.extractionError(), task.retryAt(), report);
        }
        var history = revisions.historical(runId, chapterKey.toString(), candidate.id());
        return new BookCreationRunVo.Candidate(candidate.id(), candidate.revision(), candidate.content(),
                JsonUtil.fromJson(candidate.review(), ReviewReport.class), candidate.snapshotId(), candidate.fingerprint(),
                snapshot.evidence(), details, history == null ? null : history.sourceCandidateId(),
                snapshot.placeholderId(), snapshot.placeholderRevision());
    }

    /** 卡片 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<BookCreationRunVo.ExecutionCard> cards(long bookId, long runId, UUID chapterKey) {
        requireRun(bookId, runId);
        if (chapterKey == null || runs.chapters(runId).stream()
                .noneMatch(chapter -> chapterKey.toString().equals(chapter.chapterKey()))) {
            throw invalid("章节不在整书任务范围内");
        }
        return inputs.cards(runId, chapterKey).stream()
                .map(card -> new BookCreationRunVo.ExecutionCard(card.revision(), card.card())).toList();
    }

    /** 历史候选 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BookCreationRunVo.Candidate historicalCandidate(long bookId, long runId, UUID chapterKey, long candidateId) {
        var run = requireRun(bookId, runId);
        var draft = revisions.historical(runId, chapterKey.toString(), candidateId);
        if (draft == null) {
            throw missing("未找到指定候选版本");
        }
        var snapshot = inputs.load(draft.snapshotId(), draft.fingerprint(), runId, chapterKey, bookId, run.planId());
        var report = JsonUtil.fromJson(draft.continuityReport(), BookContinuity.Report.class);
        var check = report == null ? null : new BookCreationRunVo.Continuity(null, report.passed() ? "PASSED" : "BLOCKED",
                null, null, null, report);
        return new BookCreationRunVo.Candidate(draft.id(), draft.revision(), draft.content(),
                JsonUtil.fromJson(draft.review(), ReviewReport.class), draft.snapshotId(), draft.fingerprint(),
                snapshot.evidence(), check, draft.sourceCandidateId(), snapshot.placeholderId(), snapshot.placeholderRevision());
    }

    /** 历史 */
    public List<BookCreationRunVo.CandidateVersion> history(long bookId, long runId, UUID chapterKey) {
        requireRun(bookId, runId);
        return revisions.history(runId, chapterKey.toString());
    }

    /** 重写影响 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BookCreationRunVo.RewriteImpact rewriteImpact(long bookId, long runId, UUID chapterKey) {
        return revisions.impact(requireRun(bookId, runId), chapterKey.toString());
    }

    /** 重试章节 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookCreationRunVo.Summary retryChapter(long bookId, long runId, UUID chapterKey, ChapterRetry request) {
        if (request == null || request.expectedVersion() <= 0 || chapterKey == null) {
            throw invalid("章节重试参数无效");
        }
        var mode = Objects.requireNonNullElse(request.mode(), RetryMode.EXTRACTION);
        if (mode == RetryMode.EXTRACTION) {
            if (request.candidateId() == null) {
                throw invalid("连续性重试需要候选稿 ID");
            }
            return retryExtraction(bookId, runId, chapterKey, new ExtractionRetry(request.expectedVersion(), request.candidateId()));
        }
        String reason = request.reason() == null ? "" : request.reason().strip();
        boolean confirm = Boolean.TRUE.equals(request.confirmImpact());
        if (mode == RetryMode.REWRITE && (request.candidateId() == null || request.candidateId() <= 0
                || reason.isBlank() || reason.length() > 2000)) {
            throw invalid("定向重写需要当前候选稿 ID 和 1 至 2000 字反馈");
        }
        if (mode == RetryMode.STEP && request.candidateId() != null) {
            throw invalid("失败步骤恢复仅适用于尚未生成候选稿的章节");
        }
        if (plans.lockBook(bookId) == null) {
            throw missing("作品不存在");
        }
        var run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        String command = fingerprint(new ChapterCommand(mode, chapterKey, request.candidateId(), reason, confirm));
        String recorded = runs.commandFingerprint(runId, request.expectedVersion());
        if (recorded != null && recorded.equals(command)) {
            return summary(run);
        }
        if (recorded != null || run.version() != request.expectedVersion()) {
            throw conflict("整书任务版本已变化");
        }
        if (mode == RetryMode.REWRITE) {
            revisions.rewrite(run, chapterKey.toString(), request.candidateId(), reason, confirm);
        } else {
            revisions.retryStep(run, chapterKey.toString());
        }
        requireWrite(runs.recordCommand(run.id(), run.version(), command));
        return summary(requireRun(bookId, runId));
    }

    /** 重试提取 */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BookCreationRunVo.Summary retryExtraction(long bookId, long runId, UUID chapterKey, ExtractionRetry request) {
        if (request == null || request.expectedVersion() <= 0 || request.candidateId() <= 0 || chapterKey == null) {
            throw invalid("连续性重试参数无效");
        }
        var run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        String command = fingerprint(List.of("RETRY_EXTRACTION", chapterKey, request.candidateId()));
        String recorded = runs.commandFingerprint(runId, request.expectedVersion());
        if (recorded != null && recorded.equals(command)) {
            return summary(run);
        }
        if (recorded != null || run.version() != request.expectedVersion()) {
            throw conflict("整书任务版本已变化");
        }
        continuity.retry(run, chapterKey, request.candidateId());
        requireWrite(runs.recordCommand(runId, run.version(), command));
        return summary(requireRun(bookId, runId));
    }

    /** 操作枚举 */
    public enum Operation { PAUSE, RESUME, CANCEL }

    /** 变更 */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BookCreationRunVo.Summary change(long bookId, long runId, Operation operation, Transition request) {
        if (request == null || request.expectedVersion() <= 0
                || (operation != Operation.RESUME && request.endOrdinal() != null)) {
            throw invalid("整书任务操作参数无效");
        }
        Run run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        String command = fingerprint(new RunCommand(operation, request.endOrdinal()));
        String recorded = runs.commandFingerprint(runId, request.expectedVersion());
        if (recorded != null) {
            if (!recorded.equals(command)) {
                throw conflict("此任务版本已处理其他操作");
            }
            return summary(run);
        }
        if (run.version() != request.expectedVersion()) {
            throw conflict("整书任务版本已变化");
        }
        switch (operation) {
            case PAUSE -> pause(run);
            case RESUME -> resume(run, request.endOrdinal());
            case CANCEL -> cancel(run);
        }
        requireWrite(runs.recordCommand(run.id(), run.version(), command));
        return summary(requireRun(bookId, runId));
    }

    /** 暂停 */
    private void pause(Run run) {
        switch (run.status()) {
            // 保留当前等待原因：章节子任务为 WAITING_CHILD，导演回合为 DECIDING。
            case "RUNNING" -> transition(run, "PAUSING", run.waitingReason());
            case "QUEUED", "WAITING_CONFIRMATION", "NEEDS_ATTENTION" -> transition(run, "PAUSED", run.waitingReason());
            default -> throw conflict("当前整书任务不可暂停");
        }
    }

    /** 恢复执行 */
    private void resume(Run run, Integer endOrdinal) {
        policies.requireModeAvailable(BookExecutionMode.valueOf(run.executionMode()));
        if ("WAITING_CONFIRMATION".equals(run.status()) && TRIAL.equals(run.waitingReason())) {
            confirmTrial(run, endOrdinal);
        } else {
            if (endOrdinal != null) {
                throw invalid("仅能在试写确认时调整范围");
            }
            if (!"PAUSED".equals(run.status()) && !canResumeAttention(run)) {
                throw conflict("当前整书任务不可继续");
            }
            transition(run, "QUEUED", null);
        }
        wakeup.afterTransition(run.id(), run.version() + 1);
    }

    /** 确认尝试 */
    private void confirmTrial(Run run, Integer endOrdinal) {
        int end = resolveEnd(run.startOrdinal(), Objects.requireNonNullElse(endOrdinal, run.endOrdinal()),
                runs.lastOrdinal(run.planId()), maxChaptersPerRun);
        var first = runs.chapters(run.id()).stream().filter(ch -> ch.ordinal() == run.startOrdinal()).findFirst()
                .orElseThrow(() -> conflict("试写章节不存在"));
        if (!List.of("READY", "ADOPTED").contains(first.status()) || first.candidateId() == null || first.snapshotId() == null
                || !first.continuityReady()) {
            throw conflict("试写候选稿尚未就绪");
        }
        var item = inputs.lockConfirmedItem(run.id(), UUID.fromString(first.chapterKey()));
        if (item == null) {
            throw conflict("试写章已脱离确认规划");
        }
        boolean unchanged = inputs.freeze(item).id() == first.snapshotId();
        if (!unchanged && "ADOPTED".equals(first.status())) {
            throw conflict("已采用的试写输入已变化，请核对正式正文后创建后继任务");
        }
        if (!unchanged) {
            requireWrite(runs.resetTrial(run.id(), first.chapterKey(), first.candidateId()));
        }
        if (end > run.endOrdinal()) {
            requireCount(runs.insertChapters(run.id(), run.planId(), run.endOrdinal() + 1, end), end - run.endOrdinal());
        } else if (end < run.endOrdinal()) {
            requireCount(runs.trimPendingRange(run.id(), end), run.endOrdinal() - end);
        }
        requireWrite(runs.confirmTrial(run.id(), run.version(), end, unchanged));
        publishRunStatus(run.id(), "QUEUED", null);
    }

    /** 判断是否可以恢复执行Attention */
    private boolean canResumeAttention(Run run) {
        return "NEEDS_ATTENTION".equals(run.status()) && !BookContinuityService.WAITING.equals(run.waitingReason())
                && runs.chapters(run.id()).stream()
                .noneMatch(ch -> "NEEDS_ATTENTION".equals(ch.status()) || "RUNNING".equals(ch.status()));
    }

    /** 取消 */
    private void cancel(Run run) {
        if (List.of("READY", "CANCELLED").contains(run.status())) {
            throw conflict("当前整书任务不可取消");
        }
        for (var chapter : runs.chapters(run.id())) {
            if ("RUNNING".equals(chapter.status())) {
                advancer.retainCandidate(run, chapter);
            }
        }
        runs.cancelUndelivered(run.id());
        runs.cancelUnready(run.id());
        pending.expire(run.id());
        transition(run, "CANCELLED", null);
    }

    /**
     * 基于最新正文重建任务：
     * 1) 取消旧任务（含 READY —— 前缀过期后任务已无法推进，需放开取消限制）；
     * 2) 派生新的确认版规划：续写基线按当前正文重算，保留尚未落成正文的章卡（稳定章键）与卷；
     * 3) 在剩余章节范围（新起点至原任务终点）内新建任务。
     * 已采用正文保留；原候选基于旧前文，作废属预期。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BookCreationRunVo.Summary rebuild(long bookId, long runId, BookCreationRunRequest.Rebuild request) {
        if (request == null || request.expectedVersion() == null || request.expectedVersion() <= 0) {
            throw invalid("重建任务参数无效");
        }
        var run = runs.find(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        String key = "rebuild:" + runId + ":" + request.expectedVersion();
        Run replayed = runs.findByKey(bookId, key);
        if (replayed != null) {
            return summary(replayed);
        }
        if (run.version() != request.expectedVersion()) {
            throw conflict("整书任务版本已变化，请刷新后重试");
        }
        if ("CANCELLED".equals(run.status())) {
            throw conflict("整书任务已取消，无需重建");
        }
        if (plans.lockBook(bookId) == null) {
            throw missing("作品不存在");
        }
        BookPlanRow source = plans.lock(bookId, run.planId());
        if (source == null) {
            throw missing("整书规划不存在");
        }
        if (!"CONFIRMED".equals(source.status())) {
            throw conflict("仅支持基于已确认规划的任务重建");
        }
        int oldEnd = planEnd(source, run.endOrdinal());
        // 先重建规划（写入派生规划，失败会整体回滚），仍有可写章节才取消旧任务
        Rebased rebased = rebasePlan(bookId, source, oldEnd);
        cancelForRebuild(run);
        return create(bookId, new BookCreationRunRequest(rebased.planId(), null, run.executionMode(),
                CreationMode.valueOf(run.qualityMode()), rebased.startOrdinal(), oldEnd,
                run.trialEnabled() && !run.trialConfirmed(), key, null, null));
    }

    /** 重建结果：新确认版规划 ID 与其续写起点章序。 */
    private record Rebased(long planId, int startOrdinal) {}

    /** 规划终点：优先取旧规划章数推算的终点，与任务终点取交集。 */
    private static int planEnd(BookPlanRow source, int runEnd) {
        Intent base = JsonUtil.fromJson(source.intent(), Intent.class);
        BookContinuationBaseline old = JsonUtil.fromJson(source.continuation(), BookContinuationBaseline.class);
        if (base == null || old == null || old.prefix() == null || base.chapterCount() == null
                || base.chapterCount() <= 0) {
            throw conflict("整书规划缺少有效的意图或续写基线");
        }
        int oldEnd = old.startOrdinal() + base.chapterCount() - 1;
        return runEnd > 0 && runEnd < oldEnd ? runEnd : oldEnd;
    }

    /**
     * 派生确认版规划：续写基线按当前正文重算，保留 [newStart, oldEnd] 的章卡与卷区间，
     * 丢弃已落成正文（已采用）的旧章卡。返回新规划 ID。
     */
    private Rebased rebasePlan(long bookId, BookPlanRow source, int oldEnd) {
        Intent base = JsonUtil.fromJson(source.intent(), Intent.class);
        BookContinuationBaseline old = JsonUtil.fromJson(source.continuation(), BookContinuationBaseline.class);
        if (base == null || old == null || old.prefix() == null) {
            throw conflict("整书规划缺少有效的意图或续写基线");
        }
        int oldStart = old.startOrdinal();
        List<CreateBook> rows = drafts.selectList(new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId).orderByAsc(CreateBook::getNumber));
        int newStart = BookContinuation.inspect(rows, Math.max(1, oldEnd - oldStart + 1)).baseline().startOrdinal();
        if (newStart > oldEnd) {
            throw conflict("任务范围内章节均已有正文，无需重建任务");
        }
        int newCount = oldEnd - newStart + 1;
        BookContinuationBaseline baseline = BookContinuation.inspect(rows, newCount).baseline();
        // 只保留仍待生成的章卡（稳定章键），并统计其目标字数
        int totalWords = 0;
        for (int ordinal = newStart; ordinal <= oldEnd; ordinal++) {
            String cardJson = plans.cardJson(source.id(), ordinal);
            if (cardJson == null || cardJson.isBlank()) {
                throw conflict("缺少第 " + ordinal + " 章章卡，无法重建任务");
            }
            totalWords += cardWords(cardJson);
        }
        // 卷区间裁剪到剩余范围
        record RebuiltVolume(String key, int no, int from, int to, BookPlanMapper.Volume prior) {}
        List<RebuiltVolume> volumes = new ArrayList<>();
        for (var volume : plans.listVolumes(source.id())) {
            int from = Math.max(volume.startOrdinal(), newStart);
            int to = Math.min(volume.endOrdinal(), oldEnd);
            if (from <= to) {
                volumes.add(new RebuiltVolume(volume.volumeKey(), volumes.size() + 1, from, to, volume));
            }
        }
        if (volumes.isEmpty()) {
            volumes.add(new RebuiltVolume(UUID.randomUUID().toString(), 1, newStart, oldEnd, null));
        }
        List<Integer> volumeCounts = volumes.stream().map(v -> v.to() - v.from() + 1).toList();
        Intent intent = new Intent(base.synopsis(), totalWords, newCount, base.targetChapterWords(),
                base.pov(), base.style(), base.mainCharacters(), base.lockedConstraints(), volumeCounts);
        long derived = plans.insert(bookId, source.id(), JsonUtil.toJson(intent), JsonUtil.toJson(baseline));
        plans.copyCards(source.id(), derived);
        if (newStart > oldStart) {
            plans.deleteCardsRange(derived, oldStart, newStart - 1);
        }
        plans.copyOutline(source.id(), derived);
        plans.clearVolumes(derived);
        for (var volume : volumes) {
            BookPlanMapper.Volume prior = volume.prior();
            plans.insertVolume(derived, volume.key(), volume.no(), volume.from(), volume.to(),
                    prior == null ? null : prior.targetWords(),
                    prior == null ? null : prior.goal(),
                    prior == null ? null : prior.mainConflict(),
                    prior == null ? null : prior.turn(),
                    prior == null ? null : prior.endChange(),
                    prior == null ? null : prior.nextCondition(),
                    prior == null ? null : prior.summary(),
                    prior == null ? "SUMMARY" : prior.status());
        }
        if (plans.saveDraft(derived, 1L, "GENERATING",
                Objects.requireNonNullElse(source.outline(), "{}")) != 1) {
            throw conflict("重建规划草稿失败");
        }
        for (var placeholder : baseline.placeholders()) {
            if (plans.bindPlaceholder(derived, placeholder.ordinal(), placeholder.draftId(),
                    placeholder.contentRevision()) != 1) {
                throw conflict("空占位章无法绑定到重建规划");
            }
        }
        if (plans.confirm(derived, 2L, JsonUtil.toJson(baseline)) != 1) {
            throw conflict("重建规划确认失败");
        }
        return new Rebased(derived, newStart);
    }

    /** 读取章卡目标字数（解析失败按 0 处理，由规划校验兜底）。 */
    private static int cardWords(String cardJson) {
        try {
            var node = JsonParser.parseString(cardJson).getAsJsonObject().get("targetWords");
            return node == null || node.isJsonNull() ? 0 : node.getAsInt();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** 重建前置取消：允许 READY（前缀过期后不可推进）与 CANCELLED 以外的全部状态。 */
    private void cancelForRebuild(Run run) {
        if ("CANCELLED".equals(run.status())) {
            return;
        }
        for (var chapter : runs.chapters(run.id())) {
            if ("RUNNING".equals(chapter.status())) {
                advancer.retainCandidate(run, chapter);
            }
        }
        runs.cancelUndelivered(run.id());
        runs.cancelUnready(run.id());
        pending.expire(run.id());
        transition(run, "CANCELLED", null);
    }

    /** 流转 */
    private void transition(Run run, String status, String wait) {
        requireWrite(runs.transition(run.id(), run.version(), status, wait, null));
        publishRunStatus(run.id(), status, wait);
    }

    /** 发布 run 级状态变更事件（可选注入，异常隔离）。 */
    private void publishRunStatus(long runId, String status, String waitingReason) {
        if (eventPublisher == null) {
            return;
        }
        try {
            eventPublisher.publishRunStatus(runId, status, waitingReason);
        } catch (RuntimeException e) {
            log.warn("发布 run={} 状态事件失败，已忽略: {}", runId, e.getMessage());
        }
    }

    /** 统计候选未通过且未裁定的连续性检查数（无报告或解析失败返回 null）。 */
    private static Integer countPendingContinuity(Current extraction) {
        if (extraction == null || extraction.report() == null || extraction.report().isBlank()) {
            return null;
        }
        BookContinuity.Report report = parseContinuityReport(extraction.report());
        if (report == null || report.checks() == null) {
            return null;
        }
        int count = 0;
        for (var check : report.checks()) {
            if (check != null && check.verdict() != BookContinuity.Verdict.PASS && !check.adjudicated()) {
                count++;
            }
        }
        return count;
    }

    /** 统计候选审查报告中的 HIGH 严重度问题数（无报告或解析失败返回 null）。 */
    private static Integer countHighReviewIssues(String reviewJson) {
        if (reviewJson == null || reviewJson.isBlank()) {
            return null;
        }
        try {
            ReviewReport report = JsonUtil.fromJson(reviewJson, ReviewReport.class);
            if (report == null) {
                return null;
            }
            if (report.getIssues() == null) {
                return 0;
            }
            int count = 0;
            for (var issue : report.getIssues()) {
                if (issue != null && "HIGH".equalsIgnoreCase(issue.getSeverity())) {
                    count++;
                }
            }
            return count;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static BookContinuity.Report parseContinuityReport(String json) {
        try {
            return JsonUtil.fromJson(json, BookContinuity.Report.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 轻量校验整书任务存在且归属指定作品（不加载章节、用量或审校详情）。 */
    public void requireOwnedRun(long bookId, long runId) {
        requireRun(bookId, runId);
    }

    /** 确保运行 */
    private Run requireRun(long bookId, long runId) {
        Run run = runs.find(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        return run;
    }

    /** 摘要 */
    private BookCreationRunVo.Summary summary(Run run) {
        var policy = policies.readStored(BookExecutionMode.valueOf(run.executionMode()), CreationMode.valueOf(run.qualityMode()),
                permissions(run.permissions()));
        List<String> actions = switch (run.status()) {
            case "WAITING_CONFIRMATION" -> switch (Objects.toString(run.waitingReason(), "")) {
                case TRIAL -> List.of("pause", "resume", "cancel", "rewrite");
                case "AUTHOR_QUESTION", "REWRITE_AUTHORIZATION" -> List.of("respond", "pause", "cancel");
                case "PLAN_CHANGE" -> List.of("resolve-proposal", "pause", "cancel");
                default -> List.of("cancel");
            };
            case "PAUSED" -> List.of("resume", "cancel", "rewrite", "switch", "review");
            case "READY" -> List.of("rewrite", "switch", "review");
            case "NEEDS_ATTENTION" -> attentionActions(run);
            case "PAUSING" -> List.of("cancel");
            case "QUEUED", "RUNNING" -> List.of("pause", "cancel");
            default -> List.of();
        };
        return new BookCreationRunVo.Summary(run.id(), run.bookId(), run.planId(), run.planVersion(), run.sourceRunId(),
                run.version(), run.startOrdinal(), run.endOrdinal(), run.status(), run.trialEnabled(), run.trialConfirmed(),
                run.waitingReason(), run.closeReason(), policy, actions, run.successorRunId());
    }

    /** attention动作 */
    private List<String> attentionActions(Run run) {
        var actions = new ArrayList<>(List.of("pause", "cancel"));
        var chapters = runs.chapters(run.id());
        if (chapters.stream().anyMatch(ch -> "READY".equals(ch.status()) && ch.candidateId() != null)) {
            actions.add("rewrite");
        }
        if (BookContinuityService.WAITING.equals(run.waitingReason()) && continuity.retryable(run.id())) {
            actions.add("retry-extraction");
        } else if (!BookContinuityService.WAITING.equals(run.waitingReason())) {
            if (chapters.stream().anyMatch(ch -> "NEEDS_ATTENTION".equals(ch.status()) && "FAILED".equals(ch.taskStatus()))) {
                actions.add("retry-step");
            } else if (canResumeAttention(run)) {
                actions.add("resume");
            }
        }
        actions.add("review");
        return List.copyOf(actions);
    }

    /** 权限 */
    public static JsonObject permissions(String raw) {
        try {
            return JsonParser.parseString(raw).getAsJsonObject();
        } catch (RuntimeException e) {
            throw conflict("整书权限快照格式无效");
        }
    }

    /** 确保数量 */
    private static void requireCount(int actual, int expected) {
        if (actual != expected) {
            throw conflict("任务章序与确认范围不一致");
        }
    }

    /** 无效 */
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }

    /** 缺失 */
    private static BusinessException missing(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND_ERROR, message);
    }

    /** 指纹 */
    private static String fingerprint(Object command) {
        return BookCreationSnapshot.fingerprint(JsonUtil.toJson(command));
    }

    /** 运行命令记录类 */
    private record RunCommand(Operation operation, Integer endOrdinal) {}
    /** 章节命令记录类 */
    private record ChapterCommand(RetryMode mode, UUID chapter, Long candidate, String reason, boolean confirmImpact) {}
}
