package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.module.creation.mapper.BookSettlementMapper;
import com.linpj.novel.create.module.kb.ingest.EmbeddingAuthFailures;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.module.worldstate.service.WikiCuratorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * M11 正式结算编排：核心状态事务提交 + RAG / Wiki 投影分阶段补偿。
 *
 * 幂等：每个阶段以章节版本（chapter_settlement 行）为单位 CAS 推进，重复消息直接跳过；
 * RAG/Wiki 各自独立成阶段——一方失败不拖累另一方，退避重试由补偿扫描驱动，
 * 超过最大尝试次数后停止自动重试，保留记录等待换版采用或人工处理。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterSettlementService {
    /** MAXPROJECTIONATTEMPTS */
    static final int MAX_PROJECTION_ATTEMPTS = 8;
    /** LOG */
    private static final Logger LOG = LoggerFactory.getLogger(ChapterSettlementService.class);
    /** 滚动前情摘要长度上限（超出按整行从最早章开始裁剪） */
    private static final int DIGEST_LIMIT = 6000;

    /** 书籍结算数据访问接口 */
    private final BookSettlementMapper storage;
    /** 核心 */
    private final ChapterSettlementCore core;
    /** 嵌入向量 */
    private final EmbeddingIndexService embeddings;
    /** Wiki */
    private final WikiCuratorService wiki;
    /** 章节结算Rebuild门禁类 */
    private final ChapterSettlementRebuildGate rebuildGate;

    public ChapterSettlementService(BookSettlementMapper storage, ChapterSettlementCore core,
                                    EmbeddingIndexService embeddings, WikiCuratorService wiki,
                                    ChapterSettlementRebuildGate rebuildGate) {
        this.storage = storage;
        this.core = core;
        this.embeddings = embeddings;
        this.wiki = wiki;
        this.rebuildGate = rebuildGate;
    }

    /** 处理 */
    public void process(long settlementId) {
        var row = storage.find(settlementId);
        if (row == null) {
            return;
        }
        var outcome = settleOne(settlementId, row);
        // L2 级联唤醒：本章核心结算刚提交成功 → 立即尝试推进同书下一个待结算章，
        // 把 BLOCKED 后继的解除从"补偿扫描（10s 周期）发现"变为事件驱动（末章收尾不再等待扫描）
        if (outcome == ChapterSettlementCore.Outcome.DONE) {
            cascadeSuccessor(row.bookId(), row.ordinal());
        }
    }

    /** 单条结算推进（核心事务提交 + 投影），返回核心结算结果供级联判定。 */
    private ChapterSettlementCore.Outcome settleOne(long settlementId, BookSettlementMapper.Settlement row) {
        if (storage.hasNewerRevision(row.chapterId(), row.contentRevision())) {
            storage.supersedeStages(settlementId);
            return ChapterSettlementCore.Outcome.SUPERSEDED;
        }
        var outcome = core.settle(settlementId);
        switch (outcome) {
            case DONE, ALREADY_DONE -> project(settlementId);
            case BLOCKED -> LOG.info("章节结算等待前序章完成: id={}, bookId={}, ordinal={}",
                    settlementId, row.bookId(), row.ordinal());
            case SUPERSEDED -> LOG.info("旧版结算作废: id={}, chapterId={}, revision={}",
                    settlementId, row.chapterId(), row.contentRevision());
            case FAILED -> LOG.warn("章节核心结算终态失败，等待换版采用或人工处理: id={}, ordinal={}",
                    settlementId, row.ordinal());
            case MISSING -> { }
            default -> { }
        }
        return outcome;
    }

    /**
     * 级联推进后继章：沿"最早一条 PENDING 后继"链式前进，遇到非 DONE（如中间有终态失败缺口/阻塞）
     * 立即停止，剩余交给补偿扫描兜底。
     */
    private void cascadeSuccessor(long bookId, int ordinal) {
        int current = ordinal;
        for (int guard = 0; guard < 10_000; guard++) {
            List<Long> next = storage.pendingSuccessors(bookId, current, 1);
            if (next == null || next.isEmpty()) {
                return;
            }
            long nextId = next.get(0);
            var nextRow = storage.find(nextId);
            if (nextRow == null) {
                return;
            }
            var outcome = settleOne(nextId, nextRow);
            if (outcome != ChapterSettlementCore.Outcome.DONE) {
                return;
            }
            current = nextRow.ordinal();
        }
    }

    /** RAG 回灌与 Wiki 策展（核心完成后，两阶段彼此独立） */
    private void project(long settlementId) {
        var row = storage.find(settlementId);
        if (row == null) {
            return;
        }
        if (storage.hasNewerRevision(row.chapterId(), row.contentRevision())) {
            storage.supersedeStages(settlementId);
            return;
        }
        String text = ChapterText.plainText(row.contentSnapshot());
        if (due(row.ragStatus(), row.ragAttempts())) {
            try {
                embeddings.indexChapter(row.bookId(), row.ordinal(), text);
                storage.markRagDone(settlementId);
                clearRagWarningQuietly(row.bookId());
            } catch (RuntimeException e) {
                failProjection(row.id(), row.ragAttempts(), "RAG", e);
                if (EmbeddingAuthFailures.isAuthFailure(e)) {
                    markRagWarningQuietly(row.bookId());
                }
            }
        }
        if (due(row.wikiStatus(), row.wikiAttempts())) {
            try {
                wiki.curate(row.bookId(), row.chapterId(), row.ordinal(), row.title(), text);
                storage.markWikiDone(settlementId);
            } catch (RuntimeException e) {
                failProjection(row.id(), row.wikiAttempts(), "Wiki", e);
            }
        }
        // L2：投影推进后评估重建门禁（三阶段全 DONE 时清除 rebuild 标记并唤醒等待任务）
        rebuildGate.onProjectionComplete(settlementId);
    }

    /** 警告登记/清除失败不影响结算主流程（下一次成功/失败会重新对齐）。 */
    private void markRagWarningQuietly(long bookId) {
        try {
            storage.markRagWarning(bookId, EmbeddingAuthFailures.CODE, EmbeddingAuthFailures.MESSAGE, Instant.now());
        } catch (RuntimeException e) {
            LOG.warn("书级 RAG 警告登记失败（不影响结算）: bookId={}, cause={}", bookId, e.getMessage());
        }
    }

    /** 清空RAG警告 */
    private void clearRagWarningQuietly(long bookId) {
        try {
            storage.clearRagWarning(bookId);
        } catch (RuntimeException e) {
            LOG.warn("书级 RAG 警告清除失败（不影响结算）: bookId={}, cause={}", bookId, e.getMessage());
        }
    }

    /** 失败Projection */
    private void failProjection(long id, int attempts, String phase, RuntimeException cause) {
        Instant retryAt = backoff(attempts + 1);
        if ("RAG".equals(phase)) {
            storage.markRagFailed(id, retryAt);
        } else {
            storage.markWikiFailed(id, retryAt);
        }
        LOG.warn("章节{}投影失败（退避重试）: id={}, attempt={}, cause={}", phase, id, attempts + 1,
                cause.getClass().getSimpleName());
    }

    /** backoff */
    static Instant backoff(int attempts) {
        long minutes = Math.min(1L << Math.min(attempts - 1, 5), 30L);
        return Instant.now().plusSeconds(minutes * 60);
    }

    /** due */
    private static boolean due(String status, int attempts) {
        return "PENDING".equals(status) || ("FAILED".equals(status) && attempts < MAX_PROJECTION_ATTEMPTS);
    }

    /** 滚动摘要代码合并：新章摘要追加到尾部，超限时从最早章整行裁剪 */
    static String mergeDigest(String existing, int ordinal, String title, String summary) {
        String heading = title == null || title.isBlank() ? "" : " " + title.strip();
        String entry = "第" + ordinal + "章" + heading + "：" + summary.strip();
        if (existing == null || existing.isBlank()) {
            return entry;
        }
        List<String> lines = new ArrayList<>(List.of(existing.split("\n", -1)));
        lines.add(entry);
        int total = lines.stream().mapToInt(String::length).sum() + lines.size() - 1;
        int index = 0;
        while (total > DIGEST_LIMIT && lines.size() - index > 1) {
            total -= lines.get(index).length() + 1;
            index++;
        }
        return String.join("\n", lines.subList(index, lines.size()));
    }
}
