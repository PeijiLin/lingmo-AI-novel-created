package com.linpj.novel.create.bookcreation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.agent.CriticAgent;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.mapper.novel.BookChapterStudioDecisionMapper;
import com.linpj.novel.create.mapper.novel.BookChapterStudioAnnotationMapper;
import com.linpj.novel.create.mapper.novel.BookChapterMapper;
import com.linpj.novel.create.mapper.novel.BookChapterWorkingCopyMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookPlanMapper;
import com.linpj.novel.create.mapper.novel.BookSettlementMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.BookCreationIssueResolveRequest;
import com.linpj.novel.create.pojo.dto.BookAdoptionRequest;
import com.linpj.novel.create.pojo.dto.BookAdoptionRequest.Selection;
import com.linpj.novel.create.pojo.dto.ChapterAdoptRequest;
import com.linpj.novel.create.pojo.dto.ChapterAnnotationRequest;
import com.linpj.novel.create.pojo.dto.ChapterDecisionRequest;
import com.linpj.novel.create.pojo.dto.ChapterReReviewRequest;
import com.linpj.novel.create.pojo.dto.ChapterWorkingCopyRequest;
import com.linpj.novel.create.pojo.entity.BookChapterStudioDecision;
import com.linpj.novel.create.pojo.entity.BookChapterStudioAnnotation;
import com.linpj.novel.create.pojo.entity.BookChapter;
import com.linpj.novel.create.pojo.entity.BookChapterWorkingCopy;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent.ChapterCard;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Anchor;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Annotation;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Blocker;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Canon;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Capabilities;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Comparison;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Decision;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.DecisionOption;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Dimension;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Issue;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Published;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Reference;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Review;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Versions;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.WorkingCopy;
import com.linpj.novel.create.utils.ChapterText;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 章节创作台聚合服务。
 *
 * <p>AI 候选稿保持不可变；作者编辑写入 {@code book_chapter_working_copy}，
 * 通过 {@code working_revision} 做乐观锁。读模型一次返回稿纸、版本、审校、裁定与能力标记，
 * 前端不再并发拼多个接口。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterStudioService {

    private static final int MAX_CONTENT_LENGTH = 200_000;
    private static final String BUFFER_SENTENCE = "他一时记不清了，方才那句话像一根刺，扎在他以为牢靠的记忆上。";

    private static final Map<String, String> DIMENSION_LABELS = dimensionLabels();

    private static final Map<String, Integer> SEVERITY_RANK = Map.of("HIGH", 0, "MEDIUM", 1, "LOW", 2);

    private final BookCreationRunMapper runs;
    private final BookPlanMapper plans;
    private final BookChapterWorkingCopyMapper workingCopies;
    private final BookChapterStudioDecisionMapper decisions;
    private final BookContinuityService continuity;
    private final CreateBookMapper drafts;
    private final BookCreationContextService inputs;
    private final CriticAgent critic;
    private final BookAdoptionService adoption;
    private final BookSettlementMapper settlements;
    private final BookChapterStudioAnnotationMapper annotationStore;
    private final BookChapterMapper bookChapters;

    public ChapterStudioService(BookCreationRunMapper runs, BookPlanMapper plans,
                                BookChapterWorkingCopyMapper workingCopies,
                                BookChapterStudioDecisionMapper decisions, BookContinuityService continuity,
                                CreateBookMapper drafts, BookCreationContextService inputs, CriticAgent critic,
                                BookAdoptionService adoption, BookSettlementMapper settlements,
                                BookChapterStudioAnnotationMapper annotations, BookChapterMapper bookChapters) {
        this.runs = runs;
        this.plans = plans;
        this.workingCopies = workingCopies;
        this.decisions = decisions;
        this.continuity = continuity;
        this.drafts = drafts;
        this.inputs = inputs;
        this.critic = critic;
        this.adoption = adoption;
        this.settlements = settlements;
        this.annotationStore = annotations;
        this.bookChapters = bookChapters;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChapterStudioVo studio(long bookId, long runId, UUID chapterKey) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        var chapter = requireChapter(runId, chapterKey);

        ChapterCard card = card(run.planId(), chapter.ordinal());
        var candidate = runs.candidate(runId, chapterKey.toString());
        var copy = workingCopies.find(runId, chapterKey);
        CreateBook draft = draft(bookId, chapter.ordinal());
        List<BookChapterStudioDecision> decisionRows = decisionRows(runId, chapterKey);
        Map<String, BookChapterStudioDecision> decisionByIssue = new LinkedHashMap<>();
        for (var row : decisionRows) {
            decisionByIssue.put(row.getIssueId(), row);
        }

        String candidateText = candidate != null ? ChapterText.plainText(candidate.content())
                : nullToEmpty(ChapterText.plainText(chapter.content()));
        String draftText = draft == null ? "" : ChapterText.plainText(draft.getContent());
        boolean adopted = "ADOPTED".equals(chapter.status()) && draft != null;
        String content = adopted ? draftText : copy != null ? nullToEmpty(copy.getContent()) : candidateText;
        int wordCount = adopted ? ChapterText.countWords(draftText)
                : copy != null ? intValue(copy.getWordCount()) : ChapterText.countWords(candidateText);

        ReviewReport report = parseReview(copy != null && copy.getReviewReport() != null
                ? copy.getReviewReport() : candidate == null ? null : candidate.review());
        boolean stale = copy != null && (copy.getReviewedRevision() == null
                || !copy.getReviewedRevision().equals(copy.getWorkingRevision()));
        boolean hasCandidate = candidate != null && !ChapterText.isEmpty(candidate.content());

        BookContinuity.Report continuityReport = continuityReport(runId, chapterKey);
        List<Issue> issues = issues(content, report, continuityReport, decisionByIssue);
        int highCount = (int) issues.stream()
                .filter(issue -> !issue.resolved() && "HIGH".equals(issue.severity())).count();
        int openIssueCount = (int) issues.stream().filter(issue -> !issue.resolved()).count();
        boolean reviewFresh = report != null && !stale;
        Published published = published(draft);
        boolean isPublished = published != null && published.published();
        List<Blocker> blockers = blockers(chapter, hasCandidate, report, stale, highCount, issues, adopted);
        boolean canAdopt = !adopted && blockers.isEmpty() && hasCandidate;
        String primaryAction = isPublished ? "PUBLISHED"
                : adopted ? "PUBLISH" : primaryAction(hasCandidate, highCount, stale, canAdopt);
        Decision decision = buildDecision(continuityReport, decisionRows);

        Review review = new Review(
                report == null ? "NONE" : stale ? "STALE" : "READY",
                stale,
                report == null ? null : report.getOverallScore(),
                report == null ? null : report.isApproved(),
                report == null ? null : report.getSummary(),
                dimensions(report),
                openIssueCount,
                highCount,
                copy == null ? null : copy.getReviewedRevision());

        Versions versions = new Versions(
                candidate == null ? null : candidate.id(),
                candidate == null ? null : candidate.revision(),
                draft == null ? null : draft.getId(),
                draft == null ? null : draft.getContentRevision(),
                hasCandidate);

        WorkingCopy workingCopy = adopted
                ? new WorkingCopy(copy == null ? 0L : copy.getWorkingRevision(), content, wordCount,
                copy == null || copy.getUpdatedAt() == null ? null : copy.getUpdatedAt().toInstant(),
                copy == null ? null : copy.getBaseCandidateId(), false)
                : copy == null
                ? new WorkingCopy(0L, content, wordCount, null, null, false)
                : new WorkingCopy(copy.getWorkingRevision(), content, wordCount,
                copy.getUpdatedAt() == null ? null : copy.getUpdatedAt().toInstant(),
                copy.getBaseCandidateId(), candidate != null && !content.equals(candidateText));

        ChapterStudioVo.Chapter chapterView = new ChapterStudioVo.Chapter(
                chapter.ordinal(), chapter.chapterKey(),
                card == null ? null : card.title(),
                card == null ? null : card.objective(),
                card == null ? null : card.plotTurn(),
                chapter.status(), chapter.targetWords(),
                card == null || card.qualityMode() == null ? null : card.qualityMode().name(),
                wordCount);

        Capabilities capabilities = new Capabilities(!adopted, canAdopt, adopted && !isPublished, primaryAction,
                blockers);
        Canon canon = adopted ? canon(draft) : null;
        Comparison comparison = new Comparison(candidateText, draft == null ? null : draftText, draft != null);
        return new ChapterStudioVo(chapterView, versions, workingCopy, review, issues, capabilities, decision, canon,
                comparison, annotations(runId, chapterKey), published);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkingCopy saveWorkingCopy(long bookId, long runId, UUID chapterKey,
                                       ChapterWorkingCopyRequest request, Long userId) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        ThrowsUtils.throwIf(request == null || request.content() == null, ErrorCode.PARAMS_ERROR, "正文内容不能为空");
        ThrowsUtils.throwIf(request.content().length() > MAX_CONTENT_LENGTH, ErrorCode.PARAMS_ERROR,
                "正文超过 " + MAX_CONTENT_LENGTH + " 字符上限");
        ThrowsUtils.throwIf(request.expectedRevision() == null || request.expectedRevision() < 0,
                ErrorCode.PARAMS_ERROR, "缺少工作副本版本号");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);
        var candidate = runs.candidate(runId, chapterKey.toString());
        ThrowsUtils.throwIf(candidate == null, ErrorCode.NOT_FOUND_ERROR, "章节候选稿尚未就绪");

        BookChapterWorkingCopy copy = workingCopies.find(runId, chapterKey);
        return writeWorkingCopy(runId, chapterKey, candidate.id(), copy, request.expectedRevision(),
                request.content(), userId);
    }

    /**
     * 连续性裁定：A 删改冲突句 / B 补缓冲句（写入工作副本并置审校过期）；C 不改正文。
     * 记录裁定并将候选连续性 finding 标为已裁定，使连续性状态可继续推进。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChapterStudioVo decide(long bookId, long runId, UUID chapterKey, ChapterDecisionRequest request,
                                  Long userId) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        ThrowsUtils.throwIf(request == null || request.issueId() == null || request.issueId().isBlank()
                || request.plan() == null || request.expectedRevision() < 0, ErrorCode.PARAMS_ERROR, "裁定请求无效");
        String plan = request.plan().strip().toUpperCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!List.of("A", "B", "C").contains(plan), ErrorCode.PARAMS_ERROR, "裁定方案仅支持 A/B/C");
        ThrowsUtils.throwIf(!request.issueId().startsWith("continuity:"), ErrorCode.PARAMS_ERROR,
                "仅连续性冲突支持裁定");
        String checkId = request.issueId().substring("continuity:".length());
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);
        var candidate = runs.candidate(runId, chapterKey.toString());
        ThrowsUtils.throwIf(candidate == null, ErrorCode.NOT_FOUND_ERROR, "章节候选稿尚未就绪");

        BookContinuity.Report report = continuityReport(runId, chapterKey);
        BookContinuity.Finding finding = report == null || report.checks() == null ? null
                : report.checks().stream().filter(item -> item != null && checkId.equals(item.checkId()))
                .findFirst().orElse(null);
        if (finding == null) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "问题不存在或已变化，请刷新后重试");
        }
        if (finding.verdict() == BookContinuity.Verdict.PASS) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "该问题已通过，无需裁定");
        }
        if (finding.adjudicated()) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "该问题已裁定，请刷新后重试");
        }
        List<BookChapterStudioDecision> rows = decisionRows(runId, chapterKey);
        if (rows.stream().anyMatch(row -> request.issueId().equals(row.getIssueId()))) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "该问题已裁定，请刷新后重试");
        }

        var copy = workingCopies.find(runId, chapterKey);
        long currentRevision = copy == null ? 0L : copy.getWorkingRevision();
        if (currentRevision != request.expectedRevision()) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
        }
        String current = copy != null ? nullToEmpty(copy.getContent()) : ChapterText.plainText(candidate.content());
        String next = current;
        boolean contentApplied = false;
        String note;
        switch (plan) {
            case "A" -> {
                next = removeConflictSentence(current, finding.evidence());
                contentApplied = true;
                note = "删去冲突句";
            }
            case "B" -> {
                next = insertBufferSentence(current, finding.evidence());
                contentApplied = true;
                note = "补充缓冲句";
            }
            default -> note = "标为不可靠叙述";
        }
        if (contentApplied) {
            ThrowsUtils.throwIf(next == null || next.isBlank(), ErrorCode.PARAMS_ERROR, "改稿后正文为空");
            ThrowsUtils.throwIf(next.length() > MAX_CONTENT_LENGTH, ErrorCode.PARAMS_ERROR,
                    "正文超过 " + MAX_CONTENT_LENGTH + " 字符上限");
            WorkingCopy saved = writeWorkingCopy(runId, chapterKey, candidate.id(), copy, request.expectedRevision(),
                    next, userId);
            if (workingCopies.markReviewed(runId, chapterKey, saved.revision()) != 1) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
            }
        }

        BookChapterStudioDecision row = new BookChapterStudioDecision();
        row.setRunId(runId);
        row.setChapterKey(chapterKey);
        row.setIssueId(request.issueId());
        row.setPlan(plan);
        row.setNote(note);
        row.setContentApplied(contentApplied);
        row.setCreatedBy(userId);
        row.setCreatedAt(new Date());
        try {
            decisions.insert(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "该问题已裁定，请刷新后重试");
        }

        String reason = switch (plan) {
            case "A" -> "A 案：作者删去冲突句并改稿";
            case "B" -> "B 案：作者补充缓冲句处理冲突";
            default -> "C 案：作者标为不可靠叙述";
        };
        continuity.adjudicate(bookId, runId, chapterKey, checkId,
                new BookCreationIssueResolveRequest(run.version(), candidate.id(), candidate.revision(), reason));
        return studio(bookId, runId, chapterKey);
    }

    /**
     * 重新审校：针对当前工作副本正文重跑六维 Critic，报告写回工作副本并标记为最新版本。
     * 审校使用候选冻结快照（章卡/前文/证据不变），只有待审正文换成作者当前稿。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChapterStudioVo reReview(long bookId, long runId, UUID chapterKey, ChapterReReviewRequest request,
                                    Long userId) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        ThrowsUtils.throwIf(request == null || request.expectedRevision() == null || request.expectedRevision() <= 0,
                ErrorCode.PARAMS_ERROR, "缺少工作副本版本号");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);
        var candidate = runs.candidate(runId, chapterKey.toString());
        ThrowsUtils.throwIf(candidate == null, ErrorCode.NOT_FOUND_ERROR, "章节候选稿尚未就绪");
        BookChapterWorkingCopy copy = workingCopies.find(runId, chapterKey);
        ThrowsUtils.throwIf(copy == null, ErrorCode.CONFLICT_ERROR, "尚无工作副本，候选稿自带审校结果");
        ThrowsUtils.throwIf(!copy.getWorkingRevision().equals(request.expectedRevision()),
                ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
        long revision = copy.getWorkingRevision();
        if (workingCopies.markReviewRunning(runId, chapterKey, revision) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
        }
        try {
            var snapshot = inputs.load(candidate.snapshotId(), candidate.fingerprint(), runId, chapterKey,
                    bookId, run.planId());
            var context = snapshot.critic(ChapterText.plainText(copy.getContent()), snapshot.outline());
            var result = critic.review(context);
            ThrowsUtils.throwIf(result == null || result.report() == null, ErrorCode.SYSTEM_ERROR, "审校结果为空");
            if (workingCopies.saveReview(runId, chapterKey, revision, JsonUtil.toJson(result.report()), userId) != 1) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
            }
        } catch (BusinessException e) {
            workingCopies.failReview(runId, chapterKey, revision);
            throw e;
        } catch (RuntimeException e) {
            workingCopies.failReview(runId, chapterKey, revision);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "重新审校失败：" + e.getMessage());
        }
        return studio(bookId, runId, chapterKey);
    }

    /**
     * 采用候选：统一走 {@link BookAdoptionService} 的校验、写入与正式结算。
     *
     * <p>存在工作副本时携带其版本：采用的是作者当前正文，且该版本必须已审校、无 HIGH 问题，
     * 否则由采用服务以 40900 拒绝并给出原因。
     */
    public ChapterStudioVo adopt(long bookId, long runId, UUID chapterKey, ChapterAdoptRequest request) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        ThrowsUtils.throwIf(request == null || request.expectedVersion() == null || request.expectedVersion() <= 0,
                ErrorCode.PARAMS_ERROR, "缺少任务版本号");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);
        var candidate = runs.candidate(runId, chapterKey.toString());
        ThrowsUtils.throwIf(candidate == null, ErrorCode.NOT_FOUND_ERROR, "章节候选稿尚未就绪");
        var snapshot = inputs.load(candidate.snapshotId(), candidate.fingerprint(), runId, chapterKey,
                bookId, run.planId());
        var copy = workingCopies.find(runId, chapterKey);
        adoption.adopt(bookId, runId, new BookAdoptionRequest(request.expectedVersion(), List.of(
                new Selection(chapterKey, candidate.id(), candidate.revision(), snapshot.placeholderId(),
                        snapshot.placeholderRevision(), copy == null ? null : copy.getWorkingRevision()))));
        return studio(bookId, runId, chapterKey);
    }

    /** 正典同步状态：读取本章定稿版本对应的正式结算行（核心/RAG/Wiki 三阶段）。 */
    private Canon canon(CreateBook draft) {
        try {
            var row = settlements.latestForChapter(draft.getId(), draft.getContentRevision());
            if (row == null) {
                return new Canon("NOT_SYNCED", "定稿尚未登记正典结算", null, null, null, null);
            }
            String core = row.coreStatus();
            String rag = row.ragStatus();
            String wiki = row.wikiStatus();
            String status;
            String message;
            if ("FAILED".equals(core)) {
                status = "FAILED";
                message = "正典写入失败：" + nullToEmpty(row.coreFailure());
            } else if ("DONE".equals(core) && "DONE".equals(rag) && "DONE".equals(wiki)) {
                status = "SYNCED";
                message = "已写入正典 · 章节摘要与知识库已同步";
            } else if ("DONE".equals(core)) {
                status = "SYNCING";
                message = "正典正文已写入，知识库与 Wiki 投影同步中…";
            } else {
                status = "SYNCING";
                message = "正在写入正典…";
            }
            return new Canon(status, message, row.id(), core, rag, wiki);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * 新增作者标注：锚定当前工作副本的段落与选中引文，供稿纸旁注与定位使用。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChapterStudioVo annotate(long bookId, long runId, UUID chapterKey, ChapterAnnotationRequest request,
                                    Long userId) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        ThrowsUtils.throwIf(request == null || request.note() == null || request.note().isBlank(),
                ErrorCode.PARAMS_ERROR, "批注内容不能为空");
        ThrowsUtils.throwIf(request.note().length() > 2000, ErrorCode.PARAMS_ERROR, "批注不能超过 2000 字");
        ThrowsUtils.throwIf(request.paragraph() != null && request.paragraph() < 0, ErrorCode.PARAMS_ERROR,
                "段落序号无效");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);

        BookChapterStudioAnnotation row = new BookChapterStudioAnnotation();
        row.setRunId(runId);
        row.setChapterKey(chapterKey);
        row.setParagraph(request.paragraph() == null ? 0 : request.paragraph());
        row.setQuote(request.quote());
        row.setNote(request.note().strip());
        row.setCreatedBy(userId);
        row.setCreatedAt(new Date());
        annotationStore.insert(row);
        return studio(bookId, runId, chapterKey);
    }

    /** 删除作者标注：只允许删除本任务本章下的记录。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChapterStudioVo deleteAnnotation(long bookId, long runId, UUID chapterKey, long annotationId) {
        ThrowsUtils.throwIf(chapterKey == null || annotationId <= 0, ErrorCode.PARAMS_ERROR, "标注标识无效");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);
        int deleted = annotationStore.delete(new LambdaQueryWrapper<BookChapterStudioAnnotation>()
                .eq(BookChapterStudioAnnotation::getId, annotationId)
                .eq(BookChapterStudioAnnotation::getRunId, runId)
                .eq(BookChapterStudioAnnotation::getChapterKey, chapterKey));
        ThrowsUtils.throwIf(deleted == 0, ErrorCode.NOT_FOUND_ERROR, "标注不存在或已删除");
        return studio(bookId, runId, chapterKey);
    }

    /** 引用来源：从候选冻结快照读取证据，供稿纸引用角标/气泡追溯。 */
    @Transactional(readOnly = true)
    public List<Reference> references(long bookId, long runId, UUID chapterKey) {
        ThrowsUtils.throwIf(chapterKey == null, ErrorCode.PARAMS_ERROR, "章节标识无效");
        var run = runs.find(bookId, runId);
        ThrowsUtils.throwIf(run == null, ErrorCode.NOT_FOUND_ERROR, "整书任务不存在");
        requireChapter(runId, chapterKey);
        var candidate = runs.candidate(runId, chapterKey.toString());
        ThrowsUtils.throwIf(candidate == null, ErrorCode.NOT_FOUND_ERROR, "章节候选稿尚未就绪");
        var snapshot = inputs.load(candidate.snapshotId(), candidate.fingerprint(), runId, chapterKey,
                bookId, run.planId());
        List<Reference> result = new ArrayList<>();
        if (snapshot.evidence() == null) {
            return List.of();
        }
        for (var item : snapshot.evidence()) {
            if (item == null) {
                continue;
            }
            result.add(new Reference(item.kind(), item.id(), item.seq(), item.pageId(), item.anchorId(),
                    item.chapterOrdinal(), item.sourceVersion(), item.text()));
        }
        return List.copyOf(result);
    }

    private List<Annotation> annotations(long runId, UUID chapterKey) {
        List<BookChapterStudioAnnotation> rows;
        try {
            rows = annotationStore.selectList(new LambdaQueryWrapper<BookChapterStudioAnnotation>()
                    .eq(BookChapterStudioAnnotation::getRunId, runId)
                    .eq(BookChapterStudioAnnotation::getChapterKey, chapterKey)
                    .orderByAsc(BookChapterStudioAnnotation::getParagraph)
                    .orderByAsc(BookChapterStudioAnnotation::getId));
        } catch (RuntimeException ignored) {
            return List.of();
        }
        if (rows == null) {
            return List.of();
        }
        List<Annotation> result = new ArrayList<>();
        for (var row : rows) {
            result.add(new Annotation(row.getId(),
                    row.getParagraph() == null ? 0 : row.getParagraph(),
                    row.getQuote(), row.getNote(),
                    row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant()));
        }
        return List.copyOf(result);
    }

    /** 发布状态：定稿草稿的当前内容版本是否已经是读者可见章节。 */
    private Published published(CreateBook draft) {
        if (draft == null) {
            return new Published(false, null, null);
        }
        try {
            BookChapter row = bookChapters.selectOne(new LambdaQueryWrapper<BookChapter>()
                    .eq(BookChapter::getBookId, draft.getBookId())
                    .eq(BookChapter::getChapterNum, draft.getNumber())
                    .eq(BookChapter::getSourceDraftId, draft.getId())
                    .eq(BookChapter::getSourceContentRevision, draft.getContentRevision())
                    .last("LIMIT 1"));
            return row == null ? new Published(false, null, null)
                    : new Published(true, row.getId(),
                    row.getSourceContentRevision() == null ? null : row.getSourceContentRevision().intValue());
        } catch (RuntimeException ignored) {
            return new Published(false, null, null);
        }
    }

    /* ---------------- 读模型拼装 ---------------- */

    private WorkingCopy writeWorkingCopy(long runId, UUID chapterKey, long baseCandidateId,
                                         BookChapterWorkingCopy copy, long expected, String content, Long userId) {
        int words = ChapterText.countWords(content);
        if (copy == null) {
            ThrowsUtils.throwIf(expected != 0, ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置创建，请重新加载");
            BookChapterWorkingCopy row = new BookChapterWorkingCopy();
            row.setRunId(runId);
            row.setChapterKey(chapterKey);
            row.setBaseCandidateId(baseCandidateId);
            row.setWorkingRevision(1L);
            row.setContent(content);
            row.setWordCount(words);
            row.setReviewStatus("STALE");
            row.setUpdatedBy(userId);
            Date now = new Date();
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            try {
                workingCopies.insert(row);
            } catch (DuplicateKeyException e) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置创建，请重新加载");
            }
            return new WorkingCopy(1L, content, words, now.toInstant(), baseCandidateId, true);
        }
        ThrowsUtils.throwIf(!copy.getWorkingRevision().equals(expected), ErrorCode.CONFLICT_ERROR,
                "工作副本已在其他位置更新，请重新加载");
        int updated = workingCopies.updateContent(runId, chapterKey, expected, content, words, userId);
        ThrowsUtils.throwIf(updated == 0, ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
        return new WorkingCopy(expected + 1, content, words, Instant.now(), baseCandidateId, true);
    }

    private List<BookChapterStudioDecision> decisionRows(long runId, UUID chapterKey) {
        List<BookChapterStudioDecision> rows = decisions.selectList(new LambdaQueryWrapper<BookChapterStudioDecision>()
                .eq(BookChapterStudioDecision::getRunId, runId)
                .eq(BookChapterStudioDecision::getChapterKey, chapterKey));
        if (rows == null) {
            return List.of();
        }
        List<BookChapterStudioDecision> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparing(BookChapterStudioDecision::getCreatedAt,
                Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(BookChapterStudioDecision::getId,
                Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        return sorted;
    }

    private BookCreationRunMapper.Chapter requireChapter(long runId, UUID chapterKey) {
        return runs.chapters(runId).stream()
                .filter(chapter -> chapterKey.toString().equals(chapter.chapterKey()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.PARAMS_ERROR, "章节不在整书任务范围内"));
    }

    private ChapterCard card(long planId, int ordinal) {
        try {
            String json = plans.cardJson(planId, ordinal);
            if (json == null || json.isBlank()) {
                return null;
            }
            return JsonUtil.fromJson(json, ChapterCard.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private CreateBook draft(long bookId, int ordinal) {
        try {
            return drafts.selectOne(new LambdaQueryWrapper<CreateBook>()
                    .eq(CreateBook::getBookId, bookId)
                    .eq(CreateBook::getNumber, ordinal)
                    .last("LIMIT 1"));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static ReviewReport parseReview(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonUtil.fromJson(json, ReviewReport.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static List<Dimension> dimensions(ReviewReport report) {
        List<Dimension> result = new ArrayList<>();
        Map<String, Integer> scores = report == null || report.getDimensionScores() == null
                ? Map.of() : report.getDimensionScores();
        for (String code : ReviewReport.DIMENSIONS) {
            Integer score = scores.get(code);
            result.add(new Dimension(code, DIMENSION_LABELS.getOrDefault(code, code),
                    score == null ? 0 : score, 5));
        }
        return result;
    }

    private List<Issue> issues(String content, ReviewReport report, BookContinuity.Report continuityReport,
                               Map<String, BookChapterStudioDecision> decisions) {
        List<Issue> issues = new ArrayList<>();
        if (report != null && report.getIssues() != null) {
            for (int i = 0; i < report.getIssues().size(); i++) {
                var item = report.getIssues().get(i);
                if (item == null) {
                    continue;
                }
                issues.add(new Issue("critic:" + i, "CRITIC", severity(item.getSeverity()), item.getType(),
                        item.getEvidence(), item.getProblem(), item.getSuggestion(),
                        anchor(content, item.getEvidence()), false, null));
            }
        }
        if (continuityReport != null && continuityReport.checks() != null) {
            for (int i = 0; i < continuityReport.checks().size(); i++) {
                var finding = continuityReport.checks().get(i);
                if (finding == null || finding.verdict() == BookContinuity.Verdict.PASS) {
                    continue;
                }
                String id = "continuity:" + (finding.checkId() == null ? String.valueOf(i) : finding.checkId());
                var decision = decisions.get(id);
                if (finding.adjudicated() && decision == null) {
                    continue;
                }
                boolean resolved = decision != null;
                String resolution = resolved ? "已处理 · 按 " + decision.getPlan() + " 案 · 作者裁定" : null;
                String quote = finding.evidence() == null ? null : finding.evidence().quote();
                String severity = finding.verdict() == BookContinuity.Verdict.CONFLICT ? "HIGH" : "MEDIUM";
                issues.add(new Issue(id, "CONTINUITY", severity,
                        finding.kind() == null ? null : finding.kind().name(),
                        quote, finding.description(), finding.reason(), anchor(content, quote), resolved, resolution));
            }
        }
        issues.sort(Comparator.comparingInt(issue -> SEVERITY_RANK.getOrDefault(issue.severity(), 3)));
        return issues;
    }

    private BookContinuity.Report continuityReport(long runId, UUID chapterKey) {
        try {
            var current = continuity.current(runId, chapterKey.toString());
            if (current == null || current.report() == null || current.report().isBlank()) {
                return null;
            }
            return JsonUtil.fromJson(current.report(), BookContinuity.Report.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Decision buildDecision(BookContinuity.Report report, List<BookChapterStudioDecision> rows) {
        Map<String, BookChapterStudioDecision> byIssue = new LinkedHashMap<>();
        for (var row : rows) {
            byIssue.put(row.getIssueId(), row);
        }
        if (report != null && report.checks() != null) {
            for (var finding : report.checks()) {
                if (finding == null || finding.verdict() == BookContinuity.Verdict.PASS) {
                    continue;
                }
                String issueId = "continuity:" + finding.checkId();
                if (!finding.adjudicated() && !byIssue.containsKey(issueId)) {
                    return decision(finding, issueId, null);
                }
            }
        }
        for (var row : rows) {
            if (report == null || report.checks() == null) {
                continue;
            }
            String checkId = row.getIssueId().startsWith("continuity:")
                    ? row.getIssueId().substring("continuity:".length()) : row.getIssueId();
            var finding = report.checks().stream()
                    .filter(item -> item != null && checkId.equals(item.checkId()))
                    .findFirst().orElse(null);
            if (finding != null) {
                return decision(finding, row.getIssueId(), row);
            }
        }
        return null;
    }

    private static Decision decision(BookContinuity.Finding finding, String issueId,
                                     BookChapterStudioDecision resolvedRow) {
        boolean resolved = resolvedRow != null;
        String quote = finding.evidence() == null ? null : finding.evidence().quote();
        String reason = nullToEmpty(finding.reason());
        String kind = switch (finding.kind() == null ? "" : finding.kind().name()) {
            case "LOCKED" -> "设定冲突";
            case "REVEAL" -> "剧透冲突";
            case "REQUIRED_EVENT" -> "必需事件";
            case "PRIOR_STATE" -> "前文状态冲突";
            default -> "连续性冲突";
        };
        String description = finding.description() == null || finding.description().isBlank()
                ? kind : kind + "：" + finding.description();
        String detail = resolved
                ? "已按 " + resolvedRow.getPlan() + " 案处理：" + reason
                : reason + (quote == null || quote.isBlank() ? "" : " 正文：「" + quote + "」");
        return new Decision(issueId, finding.checkId(),
                resolved ? "已裁定 · 连续性" : "待你裁定 · 连续性",
                description, detail, quote, finding.reason(), resolved,
                resolved ? resolvedRow.getPlan() : null,
                resolved ? resolvedRow.getNote() : null,
                options());
    }

    private static List<DecisionOption> options() {
        return List.of(
                new DecisionOption("A", "改冲突句", "推荐 · 删改 1 句",
                        "删去与既定设定冲突的句子，保留上下文；稿纸会减少一句。", "low", "改动 1 处"),
                new DecisionOption("B", "补一句缓冲", "+1 句 · 中风险",
                        "保留原句，在后补一句缓冲说明，把冲突转成人物认知偏差。", "medium", "新增 1 句"),
                new DecisionOption("C", "标不可靠叙述", "不改正文",
                        "不改动正文，把这条连续性判定记为不可靠叙述；稿纸保持不变。", "low", "不改正文"));
    }

    private static String removeConflictSentence(String content, BookContinuity.Evidence evidence) {
        String quote = evidence == null ? null : evidence.quote();
        String matched = locateQuote(content, quote);
        if (matched == null) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "冲突句不在当前正文中，请手动修改后重新审校");
        }
        int index = content.indexOf(matched);
        int start = index;
        while (start > 0) {
            char c = content.charAt(start - 1);
            if (c == '\n' || c == '。' || c == '！' || c == '？' || c == '!' || c == '?') {
                break;
            }
            start--;
        }
        int end = index + matched.length();
        while (end < content.length()) {
            char c = content.charAt(end);
            end++;
            if (c == '\n' || c == '。' || c == '！' || c == '？' || c == '!' || c == '?') {
                break;
            }
        }
        while (end < content.length() && "”\"」".indexOf(content.charAt(end)) >= 0) {
            end++;
        }
        String result = (content.substring(0, start) + content.substring(end)).replaceAll("\\n{3,}", "\n\n").strip();
        if (result.isBlank()) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "删去冲突句后正文为空，请手动修改");
        }
        return result;
    }

    private static String insertBufferSentence(String content, BookContinuity.Evidence evidence) {
        String quote = evidence == null ? null : evidence.quote();
        String matched = locateQuote(content, quote);
        if (matched == null) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "冲突句不在当前正文中，请手动修改后重新审校");
        }
        int index = content.indexOf(matched);
        int lineEnd = content.indexOf('\n', index + matched.length());
        if (lineEnd < 0) {
            return content + "\n" + BUFFER_SENTENCE;
        }
        return content.substring(0, lineEnd + 1) + BUFFER_SENTENCE + "\n" + content.substring(lineEnd + 1);
    }

    private static String locateQuote(String content, String quote) {
        if (content == null || quote == null || quote.isBlank()) {
            return null;
        }
        if (content.contains(quote)) {
            return quote;
        }
        String stripped = quote.strip();
        return !stripped.isEmpty() && content.contains(stripped) ? stripped : null;
    }

    private static List<Blocker> blockers(BookCreationRunMapper.Chapter chapter, boolean hasCandidate,
                                          ReviewReport report, boolean stale, int highCount, List<Issue> issues,
                                          boolean adopted) {
        if (adopted) {
            return List.of();
        }
        List<Blocker> blockers = new ArrayList<>();
        if (highCount > 0) {
            String firstHigh = issues.stream()
                    .filter(issue -> !issue.resolved() && "HIGH".equals(issue.severity()))
                    .map(Issue::id).findFirst().orElse(null);
            blockers.add(new Blocker("HIGH_ISSUES", "还有 " + highCount + " 个高优先级审校问题未处理", firstHigh));
        }
        if (report == null) {
            blockers.add(new Blocker("REVIEW_MISSING", "尚未完成审校", null));
        } else if (stale) {
            blockers.add(new Blocker("REVIEW_STALE", "正文已修改，审校结果已过期", null));
        }
        if (!chapter.continuityReady()) {
            blockers.add(new Blocker("CONTINUITY_NOT_READY", "连续性检查尚未通过", null));
        }
        if (!hasCandidate) {
            blockers.add(new Blocker("CHAPTER_NOT_READY", "章节尚未生成候选稿", null));
        } else if (!"READY".equals(chapter.status()) && !"ADOPTED".equals(chapter.status())) {
            blockers.add(new Blocker("CHAPTER_NOT_READY", "章节当前状态不可采用：" + chapter.status(), null));
        }
        return blockers;
    }

    private static String primaryAction(boolean hasCandidate, int highCount, boolean stale, boolean canAdopt) {
        if (!hasCandidate) {
            return "WAIT";
        }
        if (highCount > 0) {
            return "RESOLVE_HIGH";
        }
        if (stale) {
            return "REVIEW_STALE";
        }
        return canAdopt ? "ADOPT" : "WAIT";
    }

    private static String severity(String value) {
        if (value == null) {
            return "LOW";
        }
        String upper = value.toUpperCase(java.util.Locale.ROOT);
        return SEVERITY_RANK.containsKey(upper) ? upper : "LOW";
    }

    /** 将审校引文定位到段落与段内字符区间；找不到时返回 verified=false，前端降级为列表展示。 */
    static Anchor anchor(String content, String quote) {
        if (content == null || quote == null || quote.isBlank()) {
            return null;
        }
        int index = content.indexOf(quote);
        String matched = quote;
        if (index < 0) {
            String stripped = quote.strip();
            if (!stripped.isEmpty()) {
                index = content.indexOf(stripped);
                matched = stripped;
            }
        }
        if (index < 0) {
            return new Anchor(0, 0, 0, false);
        }
        int paragraph = 0;
        for (int i = 0; i < index; i++) {
            if (content.charAt(i) == '\n') {
                paragraph++;
            }
        }
        int lineStart = content.lastIndexOf('\n', index - 1) + 1;
        int start = index - lineStart;
        return new Anchor(paragraph, start, start + matched.length(), true);
    }

    private static Map<String, String> dimensionLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("PLOT_ADVANCE", "情节推进");
        labels.put("CHARACTER", "人物");
        labels.put("CONFLICT", "冲突");
        labels.put("PACING", "节奏");
        labels.put("PROSE", "文笔");
        labels.put("ENDING_HOOK", "章末钩子");
        return Map.copyOf(labels);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }
}
