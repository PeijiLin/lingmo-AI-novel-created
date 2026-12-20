package com.linpj.novel.create.bookcreation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.mapper.novel.BookChapterWorkingCopyMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookPlanMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.ChapterWorkingCopyRequest;
import com.linpj.novel.create.pojo.entity.BookChapterWorkingCopy;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent.ChapterCard;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Anchor;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Blocker;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Capabilities;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Dimension;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo.Issue;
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
 * 章节创作台聚合服务（Phase 0）。
 *
 * <p>AI 候选稿保持不可变；作者编辑写入 {@code book_chapter_working_copy}，
 * 通过 {@code working_revision} 做乐观锁。读模型一次返回稿纸、版本、审校与能力标记，
 * 前端不再并发拼多个接口。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterStudioService {

    private static final int MAX_CONTENT_LENGTH = 200_000;

    private static final Map<String, String> DIMENSION_LABELS = dimensionLabels();

    private static final Map<String, Integer> SEVERITY_RANK = Map.of("HIGH", 0, "MEDIUM", 1, "LOW", 2);

    private final BookCreationRunMapper runs;
    private final BookPlanMapper plans;
    private final BookChapterWorkingCopyMapper workingCopies;
    private final BookContinuityService continuity;
    private final CreateBookMapper drafts;

    public ChapterStudioService(BookCreationRunMapper runs, BookPlanMapper plans,
                                BookChapterWorkingCopyMapper workingCopies, BookContinuityService continuity,
                                CreateBookMapper drafts) {
        this.runs = runs;
        this.plans = plans;
        this.workingCopies = workingCopies;
        this.continuity = continuity;
        this.drafts = drafts;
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

        String candidateText = candidate == null ? "" : ChapterText.plainText(candidate.content());
        String content = copy != null ? nullToEmpty(copy.getContent()) : candidateText;
        int wordCount = copy != null ? intValue(copy.getWordCount()) : ChapterText.countWords(candidateText);

        ReviewReport report = parseReview(candidate == null ? null : candidate.review());
        boolean stale = copy != null && (copy.getReviewedRevision() == null
                || !copy.getReviewedRevision().equals(copy.getWorkingRevision()));
        boolean hasCandidate = candidate != null && !ChapterText.isEmpty(candidate.content());

        List<Issue> issues = issues(content, report, runId, chapterKey);
        int highCount = (int) issues.stream().filter(issue -> "HIGH".equals(issue.severity())).count();
        boolean reviewFresh = report != null && !stale;
        List<Blocker> blockers = blockers(chapter, hasCandidate, report, stale, highCount, issues);
        boolean canAdopt = blockers.isEmpty() && hasCandidate;
        String primaryAction = primaryAction(hasCandidate, highCount, stale, canAdopt);

        Review review = new Review(
                report == null ? "NONE" : stale ? "STALE" : "READY",
                stale,
                report == null ? null : report.getOverallScore(),
                report == null ? null : report.isApproved(),
                report == null ? null : report.getSummary(),
                dimensions(report),
                issues.size(),
                highCount,
                copy == null ? null : copy.getReviewedRevision());

        Versions versions = new Versions(
                candidate == null ? null : candidate.id(),
                candidate == null ? null : candidate.revision(),
                draft == null ? null : draft.getId(),
                draft == null ? null : draft.getContentRevision(),
                hasCandidate);

        WorkingCopy workingCopy = copy == null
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

        Capabilities capabilities = new Capabilities(true, canAdopt, false, primaryAction, blockers);
        return new ChapterStudioVo(chapterView, versions, workingCopy, review, issues, capabilities);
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

        String content = request.content();
        int words = ChapterText.countWords(content);
        long expected = request.expectedRevision();
        BookChapterWorkingCopy copy = workingCopies.find(runId, chapterKey);

        if (copy == null) {
            ThrowsUtils.throwIf(expected != 0, ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置创建，请重新加载");
            BookChapterWorkingCopy row = new BookChapterWorkingCopy();
            row.setRunId(runId);
            row.setChapterKey(chapterKey);
            row.setBaseCandidateId(candidate.id());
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
            return new WorkingCopy(1L, content, words, now.toInstant(), candidate.id(), true);
        }

        ThrowsUtils.throwIf(!copy.getWorkingRevision().equals(expected), ErrorCode.CONFLICT_ERROR,
                "工作副本已在其他位置更新，请重新加载");
        int updated = workingCopies.updateContent(runId, chapterKey, expected, content, words, userId);
        ThrowsUtils.throwIf(updated == 0, ErrorCode.CONFLICT_ERROR, "工作副本已在其他位置更新，请重新加载");
        return new WorkingCopy(expected + 1, content, words, Instant.now(), candidate.id(), true);
    }

    /* ---------------- 读模型拼装 ---------------- */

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

    private List<Issue> issues(String content, ReviewReport report, long runId, UUID chapterKey) {
        List<Issue> issues = new ArrayList<>();
        if (report != null && report.getIssues() != null) {
            for (int i = 0; i < report.getIssues().size(); i++) {
                var item = report.getIssues().get(i);
                if (item == null) {
                    continue;
                }
                issues.add(new Issue("critic:" + i, "CRITIC", severity(item.getSeverity()), item.getType(),
                        item.getEvidence(), item.getProblem(), item.getSuggestion(), anchor(content, item.getEvidence())));
            }
        }
        BookContinuity.Report continuityReport = continuityReport(runId, chapterKey);
        if (continuityReport != null && continuityReport.checks() != null) {
            for (int i = 0; i < continuityReport.checks().size(); i++) {
                var finding = continuityReport.checks().get(i);
                if (finding == null || finding.verdict() == BookContinuity.Verdict.PASS || finding.adjudicated()) {
                    continue;
                }
                String id = "continuity:" + (finding.checkId() == null ? String.valueOf(i) : finding.checkId());
                String quote = finding.evidence() == null ? null : finding.evidence().quote();
                String severity = finding.verdict() == BookContinuity.Verdict.CONFLICT ? "HIGH" : "MEDIUM";
                issues.add(new Issue(id, "CONTINUITY", severity, finding.kind() == null ? null : finding.kind().name(),
                        quote, finding.description(), finding.reason(), anchor(content, quote)));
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

    private static List<Blocker> blockers(BookCreationRunMapper.Chapter chapter, boolean hasCandidate,
                                          ReviewReport report, boolean stale, int highCount, List<Issue> issues) {
        List<Blocker> blockers = new ArrayList<>();
        if (highCount > 0) {
            String firstHigh = issues.stream()
                    .filter(issue -> "HIGH".equals(issue.severity()))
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
