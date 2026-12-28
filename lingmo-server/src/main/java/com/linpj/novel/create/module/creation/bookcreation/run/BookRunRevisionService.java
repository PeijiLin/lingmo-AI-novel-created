package com.linpj.novel.create.module.creation.bookcreation.run;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookCandidateReuse;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;

/** 书籍运行修订号服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRunRevisionService {
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 修订号 */
    private final BookRunRevisionMapper revisions;
    /** 草稿 */
    private final CreateBookMapper drafts;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 复用 */
    private final BookCandidateReuse reuse;
    /** 输入 */
    private final BookCreationContextService inputs;
    /** 输入守卫 */
    private final InputGuard inputGuard;
    /** 书籍依赖 */
    private final com.linpj.novel.create.module.creation.mapper.BookDependencyMapper bookDependencies;
    /** Wiki页面 */
    private final WikiPageService wikiPages;

    public BookRunRevisionService(BookCreationRunMapper runs, BookRunRevisionMapper revisions, CreateBookMapper drafts,
                                  BookCreationExecution executions, BookRunWakeup wakeup, BookCandidateReuse reuse,
                                  BookCreationContextService inputs, InputGuard inputGuard,
                                  com.linpj.novel.create.module.creation.mapper.BookDependencyMapper bookDependencies,
                                  WikiPageService wikiPages) {
        this.runs = runs;
        this.revisions = revisions;
        this.drafts = drafts;
        this.executions = executions;
        this.wakeup = wakeup;
        this.reuse = reuse;
        this.inputs = inputs;
        this.inputGuard = inputGuard;
        this.bookDependencies = bookDependencies;
        this.wikiPages = wikiPages;
    }

    /** 影响 */
    BookCreationRunVo.RewriteImpact impact(Run run, String chapterKey) {
        return impact(run, chapterKey, runs.chapters(run.id()));
    }

    /** 影响 */
    private BookCreationRunVo.RewriteImpact impact(Run run, String chapterKey, List<BookCreationRunMapper.Chapter> chapters) {
        var target = chapters.stream().filter(ch -> chapterKey.equals(ch.chapterKey())).findFirst()
                .orElseThrow(() -> conflict("章节不在整书任务范围内"));
        if (!"READY".equals(target.status()) || target.candidateId() == null) {
            throw conflict("重写仅适用于当前未采用的候选稿");
        }
        var previous = chapters.stream().filter(ch -> ch.ordinal() < target.ordinal()).toList();
        if (previous.stream().anyMatch(ch -> !"ADOPTED".equals(ch.status()) && !ch.continuityReady())) {
            throw conflict("请先处理具有未决问题的前序章节");
        }
        var suffix = chapters.stream().filter(ch -> ch.ordinal() >= target.ordinal()).toList();
        if (suffix.stream().anyMatch(ch -> "ADOPTED".equals(ch.status())) || drafts.selectList(
                new LambdaQueryWrapper<CreateBook>().eq(CreateBook::getBookId, run.bookId())
                        .between(CreateBook::getNumber, target.ordinal(), run.endOrdinal()))
                .stream().anyMatch(row -> !ChapterText.isEmpty(ChapterText.plainText(row.getContent())))) {
            throw conflict("重写范围内已有正式正文，请通过章节编辑器修改");
        }
        // L3：沿依赖账本传播影响——CHAPTER 前序链、引用被改写章证据的 EVIDENCE 边，
        // 以及引用页版本已变化的 WIKI 边；任一后序候选缺账本即退回保守后缀（绝不静默缩小范围）。
        var byDependent = bookDependencies.byRun(run.id()).stream()
                .collect(Collectors.groupingBy(
                        com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency::dependentOrdinal));
        var wikiVersions = loadWikiVersions(run.bookId(), byDependent);
        java.util.Set<Integer> reachable = new java.util.HashSet<>();
        reachable.add(target.ordinal());
        boolean changed = true;
        while (changed) {
            changed = false;
            for (var entry : byDependent.entrySet()) {
                if (reachable.contains(entry.getKey())) {
                    continue;
                }
                boolean hit = entry.getValue().stream().anyMatch(dependency ->
                        (dependency.sourceOrdinal() != null && reachable.contains(dependency.sourceOrdinal())
                                && ("CHAPTER".equals(dependency.sourceKind())
                                || "EVIDENCE".equals(dependency.sourceKind())))
                        || wikiChanged(dependency, wikiVersions));
                if (hit) {
                    reachable.add(entry.getKey());
                    changed = true;
                }
            }
        }
        List<Integer> affected = new ArrayList<>();
        List<BookCreationRunVo.DependencyEvidence> evidence = new ArrayList<>();
        boolean conservative = false;
        for (var chapter : suffix) {
            if (chapter.ordinal() <= target.ordinal() || chapter.candidateId() == null) {
                continue;
            }
            var recorded = byDependent.get(chapter.ordinal());
            if (recorded == null || recorded.isEmpty()) {
                conservative = true;
                affected.add(chapter.ordinal());
                evidence.add(new BookCreationRunVo.DependencyEvidence(chapter.ordinal(), "无依赖记录：保守失效"));
            } else if (reachable.contains(chapter.ordinal())) {
                affected.add(chapter.ordinal());
                evidence.add(new BookCreationRunVo.DependencyEvidence(chapter.ordinal(), "依赖已改写章节的候选/证据"));
            }
        }
        return new BookCreationRunVo.RewriteImpact(run.version(), target.candidateId(), target.ordinal(),
                run.endOrdinal(), List.copyOf(affected), List.copyOf(evidence), conservative);
    }

    /**
     * WIKI 依赖按引用时记录的页版本判定：页版本变化或页已不存在 ⇒ 该后章候选受影响。
     * 旧账本没有版本信息时保持原行为（不额外扩大失效范围）。
     */
    private static boolean wikiChanged(com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency dependency,
                                       java.util.Map<Long, Integer> currentVersions) {
        if (!"WIKI".equals(dependency.sourceKind()) || dependency.sourceId() == null
                || !dependency.sourceId().startsWith("wiki:")) {
            return false;
        }
        String expected = recordedSourceVersion(dependency.detail());
        if (expected == null) {
            return false;
        }
        Long pageId = parsePageId(dependency.sourceId());
        if (pageId == null) {
            return true;
        }
        Integer current = currentVersions.get(pageId);
        return current == null || !expected.equals(String.valueOf(current));
    }

    /** 加载Wiki版本 */
    private java.util.Map<Long, Integer> loadWikiVersions(long bookId,
            java.util.Map<Integer, List<com.linpj.novel.create.module.creation.mapper.BookDependencyMapper.Dependency>> byDependent) {
        boolean hasWiki = byDependent.values().stream().flatMap(List::stream)
                .anyMatch(dependency -> "WIKI".equals(dependency.sourceKind()));
        if (!hasWiki) {
            return java.util.Map.of();
        }
        try {
            java.util.Map<Long, Integer> versions = new java.util.HashMap<>();
            for (var page : wikiPages.listPages(bookId, null, "ALL")) {
                if (page.getId() != null && page.getVersion() != null) {
                    versions.put(page.getId(), page.getVersion());
                }
            }
            return versions;
        } catch (RuntimeException e) {
            // 查询失败按全部失效处理（宁可多失效，不静默留下陈旧候选）
            return java.util.Map.of();
        }
    }

    /** 已记录来源版本 */
    private static String recordedSourceVersion(String detail) {
        if (detail == null || detail.isBlank()) {
            return null;
        }
        try {
            java.util.Map<?, ?> parsed = JsonUtil.fromJson(detail, java.util.Map.class);
            Object value = parsed == null ? null : parsed.get("sourceVersion");
            return value == null ? null : String.valueOf(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 解析页面ID */
    private static Long parsePageId(String sourceId) {
        try {
            return Long.parseLong(sourceId.substring("wiki:".length()));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 重写 */
    @Transactional(propagation = Propagation.MANDATORY)
    void rewrite(Run run, String chapterKey, long candidateId, String feedback, boolean confirmImpact) {
        if (!List.of("READY", "PAUSED", "NEEDS_ATTENTION", "WAITING_CONFIRMATION").contains(run.status())
                || revisions.hasLiveWork(run.id())) {
            throw conflict("请先暂停整书任务并等待当前工作收尾");
        }
        if (revisions.hasOtherActiveRun(run.bookId(), run.id())) {
            throw conflict("该作品已有其他活跃的整书任务");
        }
        rewriteCore(run, chapterKey, candidateId, feedback, confirmImpact);
        requireWrite(runs.transition(run.id(), run.version(), "QUEUED", null, null));
        wakeup.afterTransition(run.id(), run.version() + 1);
    }

    /**
     * A4 导演授权重写：作者已批准的重写只使后缀失效并绑定重写来源，
     * 由协调器负责回 QUEUED（不在此处迁移状态）。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rewriteForDirector(Run run, String chapterKey, long candidateId, String feedback) {
        if (revisions.hasLiveWork(run.id())) {
            throw conflict("请先等待当前工作收尾");
        }
        if (revisions.hasOtherActiveRun(run.bookId(), run.id())) {
            throw conflict("该作品已有其他活跃的整书任务");
        }
        rewriteCore(run, chapterKey, candidateId, feedback, true);
    }

    /** 重写核心 */
    private void rewriteCore(Run run, String chapterKey, long candidateId, String feedback, boolean confirmImpact) {
        var chapters = runs.chapters(run.id());
        var impact = impact(run, chapterKey, chapters);
        if (impact.candidateId() != candidateId) {
            throw conflict("当前候选已变化，请重新预览重写影响");
        }
        if (!impact.laterCandidates().isEmpty() && !confirmImpact) {
            throw conflict("重写将使后续候选失效，请先确认影响范围");
        }
        var input = new AiChatRequest();
        input.setBookId(run.bookId());
        input.setUserInput(feedback);
        var verdict = inputGuard.precheck(input);
        if (verdict.blocked()) {
            throw conflict(verdict.reason());
        }
        verifyPrefix(run, chapters, impact.fromOrdinal());
        if (impact.conservative()) {
            revisions.cancelSuffix(run.id(), impact.fromOrdinal());
            if (revisions.invalidateRewrite(run.id(), impact.fromOrdinal(), candidateId, feedback)
                    != impact.endOrdinal() - impact.fromOrdinal() + 1) {
                throw conflict("重写范围已变化，请刷新后重试");
            }
            return;
        }
        // L4：依赖证据完整时只作废受影响章（目标章 + 传播可达章）。
        List<Integer> ordinals = new ArrayList<>();
        ordinals.add(impact.fromOrdinal());
        ordinals.addAll(impact.laterCandidates());
        revisions.cancelOrdinals(run.id(), ordinals);
        if (revisions.invalidateRewriteOrdinals(run.id(), ordinals, impact.fromOrdinal(), candidateId, feedback)
                != ordinals.size()) {
            throw conflict("重写范围已变化，请刷新后重试");
        }
    }

    /** 重试步骤 */
    @Transactional(propagation = Propagation.MANDATORY)
    void retryStep(Run run, String chapterKey) {
        // PAUSED 同样可恢复：任务可在需处理时被暂停（章节面板按章节状态展示「重试本章」），
        // 且推进器不会自动重排 FAILED 章节——只认 NEEDS_ATTENTION 会让暂停后的重试无路可走。
        boolean recoverable = "NEEDS_ATTENTION".equals(run.status()) || "PAUSED".equals(run.status());
        if (!recoverable
                || revisions.hasOtherActiveRun(run.bookId(), run.id()) || revisions.hasLiveWork(run.id())) {
            throw conflict("当前整书任务不能恢复章节步骤");
        }
        if (BookContinuityService.WAITING.equals(run.waitingReason())) {
            // 连续性待处理不是章节执行步骤失败：恢复动作是对候选报告裁定、重新提取或定向重写
            throw conflict("连续性待处理：请先对候选报告裁定误报、重新提取或定向重写，无法恢复章节步骤");
        }
        var chapters = runs.chapters(run.id());
        var target = chapters.stream().filter(ch -> "NEEDS_ATTENTION".equals(ch.status()))
                .findFirst().orElseThrow(() -> conflict("没有可恢复的章节执行步骤"));
        if (!chapterKey.equals(target.chapterKey()) || target.taskId() == null || !"FAILED".equals(target.taskStatus())) {
            throw conflict("仅能恢复首个失败章节的已有步骤");
        }
        if (!inputs.matchesExecution(run.id(), UUID.fromString(chapterKey), target.taskId())) {
            throw conflict("失败步骤的输入已变化，请重新规划或创建后继任务");
        }
        verifyPrefix(run, chapters, target.ordinal());
        requireWrite(revisions.reopenFailed(run.id(), target.taskId()));
        requireWrite(revisions.resumeFailed(run.id(), chapterKey, target.taskId()));
        requireWrite(runs.transition(run.id(), run.version(), "RUNNING", "WAITING_CHILD", null));
        executions.requeueManualChapter(target.taskId(), run.version());
    }

    /** 校验前缀 */
    private void verifyPrefix(Run run, List<BookCreationRunMapper.Chapter> chapters, int from) {
        for (var chapter : chapters) {
            if (chapter.ordinal() >= from) {
                return;
            }
            if (!"ADOPTED".equals(chapter.status())) {
                var item = inputs.lockConfirmedItem(run.id(), UUID.fromString(chapter.chapterKey()));
                if (item == null || !chapter.continuityReady() || chapter.snapshotId() == null
                        || inputs.freeze(item).id() != chapter.snapshotId()) {
                    throw conflict("第 " + chapter.ordinal() + " 章的候选输入已变化，请从该章开始重写或建立后继任务");
                }
            }
        }
    }

    /** seal */
    @Transactional(propagation = Propagation.MANDATORY)
    void seal(Run run) {
        if (!List.of("PAUSED", "READY").contains(run.status()) || revisions.hasLiveWork(run.id())
                || revisions.hasOtherActiveRun(run.bookId(), run.id())) {
            throw conflict("请先暂停来源任务并等待收尾，且确保该作品没有其他活跃任务");
        }
        requireWrite(runs.transition(run.id(), run.version(), "CANCELLED", null, "SUPERSEDED"));
        revisions.cancelSuffix(run.id(), run.startOrdinal());
    }

    /** 完成Switch */
    @Transactional(propagation = Propagation.MANDATORY)
    void completeSwitch(Run source, long successor, long targetPlanId, int start, int end, boolean trial) {
        reuse.copyPrefix(source, successor, targetPlanId, start, end, trial);
        revisions.invalidateSealed(source.id());
        requireWrite(revisions.linkSuccessor(source.id(), successor));
    }

    /** 历史 */
    BookRunRevisionMapper.Historical historical(long runId, String chapterKey, long id) {
        return revisions.historical(runId, chapterKey, id);
    }

    /** 历史 */
    List<BookCreationRunVo.CandidateVersion> history(long runId, String chapterKey) {
        return revisions.history(runId, chapterKey).stream().map(row -> new BookCreationRunVo.CandidateVersion(
                row.id(), row.revision(), row.sourceCandidateId())).toList();
    }
}
