package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * M11 正式结算数据访问：chapter_settlement 阶段状态机 + book_creation_book_state 结算水位。
 *
 * 阶段状态：PENDING / DONE / FAILED / SUPERSEDED；核心 FAILED 携带 core_failure（终态，不自动重试），
 * RAG/Wiki FAILED 携带退避重试信息（补偿扫描按 attempts/retry_at 控制）。
 */
@Mapper
public interface BookSettlementMapper {

    record Settlement(long id, long bookId, long chapterId, long contentRevision, int ordinal,
                      String title, String coreStatus, String coreFailure,
                      String ragStatus, int ragAttempts, Instant ragRetryAt,
                      String wikiStatus, int wikiAttempts, Instant wikiRetryAt,
                      String contentSnapshot, String extraction) {}

    record BookState(long bookId, long baselineRevision, int settledThroughOrdinal, Integer rebuildFromOrdinal) {}

    String SETTLEMENT = """
            SELECT s.id, s.book_id, s.chapter_id, s.content_revision, s.ordinal, d.title,
                   s.core_status, s.core_failure, s.rag_status, s.rag_attempts, s.rag_retry_at,
                   s.wiki_status, s.wiki_attempts, s.wiki_retry_at,
                   s.content_snapshot::text AS content_snapshot, s.extraction::text AS extraction
            FROM chapter_settlement s LEFT JOIN create_book d ON d.id=s.chapter_id
            """;

    @Select(SETTLEMENT + " WHERE s.id=#{id}")
    Settlement find(@Param("id") long id);

    @Select(SETTLEMENT + " WHERE s.id=#{id} FOR UPDATE OF s")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Settlement lock(@Param("id") long id);

    /** 同章是否存在更新的采用版本（旧版本晚到一律让位，不覆盖新版本） */
    @Select("""
            SELECT EXISTS(SELECT 1 FROM chapter_settlement
                WHERE chapter_id=#{chapterId} AND content_revision>#{revision})
            """)
    boolean hasNewerRevision(@Param("chapterId") long chapterId, @Param("revision") long revision);

    /** 同书是否存在尚未完成核心结算的前序章（按章序推进正式状态） */
    @Select("""
            SELECT EXISTS(SELECT 1 FROM chapter_settlement
                WHERE book_id=#{bookId} AND ordinal<#{ordinal} AND core_status IN ('PENDING','FAILED'))
            """)
    boolean hasPendingPredecessor(@Param("bookId") long bookId, @Param("ordinal") int ordinal);

    /** 同章已核心结算过的最新版本（改稿重结算与后缀重建判定） */
    @Select("""
            SELECT MAX(content_revision) FROM chapter_settlement
                WHERE chapter_id=#{chapterId} AND core_status='DONE' AND id<>#{id}
            """)
    Long settledRevision(@Param("chapterId") long chapterId, @Param("id") long id);

    @Insert("INSERT INTO book_creation_book_state(book_id) VALUES(#{bookId}) ON CONFLICT DO NOTHING")
    int initState(@Param("bookId") long bookId);

    @Select("""
            SELECT book_id, baseline_revision, settled_through_ordinal, rebuild_from_ordinal
            FROM book_creation_book_state WHERE book_id=#{bookId} FOR UPDATE
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    BookState lockState(@Param("bookId") long bookId);

    @Update("""
            UPDATE book_creation_book_state
            SET settled_through_ordinal=GREATEST(settled_through_ordinal, #{ordinal})
            WHERE book_id=#{bookId}
            """)
    int advanceWatermark(@Param("bookId") long bookId, @Param("ordinal") int ordinal);

    @Update("""
            UPDATE book_creation_book_state
            SET rebuild_from_ordinal=LEAST(COALESCE(rebuild_from_ordinal, #{ordinal}), #{ordinal})
            WHERE book_id=#{bookId}
            """)
    int markRebuildFrom(@Param("bookId") long bookId, @Param("ordinal") int ordinal);

    @Update("UPDATE chapter_settlement SET core_status='DONE' WHERE id=#{id} AND core_status IN ('PENDING','FAILED')")
    int markCoreDone(@Param("id") long id);

    /** 核心结算契约失败（终态）：登记原因，不再自动重试；由新采用版本换版解除阻塞 */
    @Update("""
            UPDATE chapter_settlement SET core_status='FAILED', core_failure=#{failure}
            WHERE id=#{id} AND core_status IN ('PENDING','FAILED')
            """)
    int markCoreFailed(@Param("id") long id, @Param("failure") String failure);

    /** 旧版本被新采用版本取代：未完成阶段全部作废；已完成保持审计（投影由新版本覆盖） */
    @Update("""
            UPDATE chapter_settlement
            SET core_status=CASE WHEN core_status IN ('PENDING','FAILED') THEN 'SUPERSEDED' ELSE core_status END,
                rag_status=CASE WHEN rag_status IN ('PENDING','FAILED') THEN 'SUPERSEDED' ELSE rag_status END,
                wiki_status=CASE WHEN wiki_status IN ('PENDING','FAILED') THEN 'SUPERSEDED' ELSE wiki_status END
            WHERE id=#{id}
            """)
    int supersedeStages(@Param("id") long id);

    @Update("""
            UPDATE chapter_settlement SET rag_status='DONE', rag_retry_at=NULL
            WHERE id=#{id} AND rag_status IN ('PENDING','FAILED')
            """)
    int markRagDone(@Param("id") long id);

    @Update("""
            UPDATE chapter_settlement SET rag_status='FAILED', rag_attempts=rag_attempts+1, rag_retry_at=#{retryAt}
            WHERE id=#{id} AND rag_status IN ('PENDING','FAILED')
            """)
    int markRagFailed(@Param("id") long id, @Param("retryAt") Instant retryAt);

    @Update("""
            UPDATE chapter_settlement SET wiki_status='DONE', wiki_retry_at=NULL
            WHERE id=#{id} AND wiki_status IN ('PENDING','FAILED')
            """)
    int markWikiDone(@Param("id") long id);

    @Update("""
            UPDATE chapter_settlement SET wiki_status='FAILED', wiki_attempts=wiki_attempts+1, wiki_retry_at=#{retryAt}
            WHERE id=#{id} AND wiki_status IN ('PENDING','FAILED')
            """)
    int markWikiFailed(@Param("id") long id, @Param("retryAt") Instant retryAt);

    /** 补偿扫描：按书内章序取待推进的结算记录（核心未完成或 RAG/Wiki 到期可重试） */
    @Select("""
            SELECT s.id FROM chapter_settlement s
            WHERE (s.core_status='PENDING' OR (s.core_status='FAILED' AND s.core_failure IS NULL)
                   OR (s.core_status='DONE' AND (
                       (s.rag_status='FAILED' AND s.rag_attempts<8
                           AND (s.rag_retry_at IS NULL OR s.rag_retry_at<=clock_timestamp()))
                       OR (s.wiki_status='FAILED' AND s.wiki_attempts<8
                           AND (s.wiki_retry_at IS NULL OR s.wiki_retry_at<=clock_timestamp())))))
            ORDER BY s.book_id, s.ordinal, s.id
            LIMIT #{limit}
            """)
    List<Long> due(@Param("limit") int limit);
}
