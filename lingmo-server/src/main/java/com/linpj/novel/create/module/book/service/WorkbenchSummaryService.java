package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 作者工作台批量摘要聚合服务。
 * 通过可选 SPI 读取整书运行进度，避免 module.book 反向依赖 module.creation。
 */
@Service
public class WorkbenchSummaryService {

    private static final Logger log = LoggerFactory.getLogger(WorkbenchSummaryService.class);

    private final BookInfoService bookInfoService;
    private final CreateBookMapper createBookMapper;
    private WorkbenchRunSummaryProvider runSummaryProvider;

    public WorkbenchSummaryService(BookInfoService bookInfoService, CreateBookMapper createBookMapper) {
        this.bookInfoService = bookInfoService;
        this.createBookMapper = createBookMapper;
    }

    /** 整书创作关闭时无实现 Bean，保持为 null 并返回 activeRun = null。 */
    @Autowired(required = false)
    public void setRunSummaryProvider(WorkbenchRunSummaryProvider runSummaryProvider) {
        this.runSummaryProvider = runSummaryProvider;
    }

    /** 按作者用户 ID 聚合其全部作品的草稿摘要与进行中运行状态。 */
    public WorkbenchSummaryVo summarizeForUser(Long userId) {
        List<BookInfoListVo> books = bookInfoService.queryBookListByAuthorId(userId);
        if (books == null || books.isEmpty()) {
            return new WorkbenchSummaryVo(null, List.of());
        }
        List<Long> bookIds = books.stream()
                .filter(Objects::nonNull)
                .map(BookInfoListVo::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (bookIds.isEmpty()) {
            return new WorkbenchSummaryVo(null, List.of());
        }

        Map<Long, CreateBookMapper.DraftSummaryRow> draftsByBookId = loadDraftSummaries(bookIds);
        Map<Long, WorkbenchSummaryVo.ActiveRun> runsByBookId = loadActiveRuns(bookIds);

        List<WorkbenchSummaryVo.BookSummary> items = new ArrayList<>(bookIds.size());
        for (Long bookId : bookIds) {
            CreateBookMapper.DraftSummaryRow draft = draftsByBookId.get(bookId);
            WorkbenchSummaryVo.LatestChapter latestChapter = draft == null ? null
                    : new WorkbenchSummaryVo.LatestChapter(
                            draft.latestChapterId(),
                            draft.latestChapterNumber(),
                            draft.latestChapterTitle(),
                            draft.latestChapterWordCount(),
                            draft.latestChapterUpdatedTime());
            items.add(new WorkbenchSummaryVo.BookSummary(
                    bookId,
                    draft == null ? 0 : draft.chapterCount(),
                    draft == null ? 0L : draft.totalWordCount(),
                    latestChapter,
                    runsByBookId.get(bookId)));
        }
        return new WorkbenchSummaryVo(resolveLastEditedBookId(items), items);
    }

    private Map<Long, CreateBookMapper.DraftSummaryRow> loadDraftSummaries(List<Long> bookIds) {
        List<CreateBookMapper.DraftSummaryRow> rows = createBookMapper.summarizeDraftsByBookIds(bookIds);
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, CreateBookMapper.DraftSummaryRow> byBookId = new HashMap<>(rows.size());
        for (CreateBookMapper.DraftSummaryRow row : rows) {
            if (row != null) {
                byBookId.put(row.bookId(), row);
            }
        }
        return byBookId;
    }

    private Map<Long, WorkbenchSummaryVo.ActiveRun> loadActiveRuns(List<Long> bookIds) {
        if (runSummaryProvider == null) {
            return Map.of();
        }
        try {
            Map<Long, WorkbenchSummaryVo.ActiveRun> runs = runSummaryProvider.findActiveRuns(bookIds);
            return runs == null ? Map.of() : runs;
        } catch (RuntimeException e) {
            // 整书子模块异常不应拖垮工作台摘要主响应
            log.warn("加载工作台整书运行摘要失败，降级为空: bookCount={}", bookIds.size(), e);
            return Map.of();
        }
    }

    private Long resolveLastEditedBookId(List<WorkbenchSummaryVo.BookSummary> items) {
        Long bestDraftBookId = null;
        Instant bestDraftTime = null;
        long bestDraftChapterId = Long.MIN_VALUE;

        Long bestRunBookId = null;
        long bestRunId = Long.MIN_VALUE;

        for (WorkbenchSummaryVo.BookSummary item : items) {
            WorkbenchSummaryVo.LatestChapter latest = item.latestChapter();
            if (latest != null) {
                boolean isNewer = bestDraftBookId == null
                        || isNewerDraft(latest.updatedTime(), latest.chapterId(), bestDraftTime, bestDraftChapterId);
                if (isNewer) {
                    bestDraftBookId = item.bookId();
                    bestDraftTime = latest.updatedTime();
                    bestDraftChapterId = latest.chapterId();
                }
            }
            WorkbenchSummaryVo.ActiveRun run = item.activeRun();
            if (run != null && (bestRunBookId == null || run.runId() > bestRunId)) {
                bestRunBookId = item.bookId();
                bestRunId = run.runId();
            }
        }
        return bestDraftBookId != null ? bestDraftBookId : bestRunBookId;
    }

    private boolean isNewerDraft(Instant candidateTime, long candidateChapterId,
                                 Instant bestTime, long bestChapterId) {
        if (candidateTime != null && bestTime == null) {
            return true;
        }
        if (candidateTime == null && bestTime != null) {
            return false;
        }
        if (candidateTime != null) {
            int cmp = candidateTime.compareTo(bestTime);
            if (cmp != 0) {
                return cmp > 0;
            }
        }
        return candidateChapterId > bestChapterId;
    }
}
