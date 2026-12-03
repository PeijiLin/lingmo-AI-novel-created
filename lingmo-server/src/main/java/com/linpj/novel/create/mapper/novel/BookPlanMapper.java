package com.linpj.novel.create.mapper.novel;

import com.linpj.novel.create.bookcreation.BookPlanRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface BookPlanMapper {
    @Select("SELECT id FROM book_info WHERE id=#{bookId} FOR UPDATE")
    Long lockBook(@Param("bookId") long bookId);

    @Select(value = """
            INSERT INTO book_creation_plan (book_id, revision, source_plan_id, status, intent, continuation)
            SELECT #{bookId}, COALESCE(MAX(revision), 0) + 1, #{sourcePlanId,jdbcType=BIGINT},
                   'GENERATING', CAST(#{intent} AS jsonb), CAST(#{continuation} AS jsonb)
            FROM book_creation_plan WHERE book_id=#{bookId}
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    long insert(@Param("bookId") long bookId, @Param("sourcePlanId") Long sourcePlanId, @Param("intent") String intent,
                @Param("continuation") String continuation);

    String PLAN_QUERY = """
            SELECT p.id, p.book_id, p.revision, p.version, p.source_plan_id, p.status,
                   CAST(p.intent AS text) AS intent, CAST(p.story_plan AS text) AS outline,
                   CAST(COALESCE((SELECT jsonb_agg(c.card ORDER BY c.ordinal)
                      FROM book_creation_plan_chapter c WHERE c.plan_id=p.id), '[]'::jsonb) AS text) AS cards,
                   p.failure, CAST(p.continuation AS text) AS continuation
            FROM book_creation_plan p WHERE p.id=#{planId} AND p.book_id=#{bookId}
            """;

    @Select(PLAN_QUERY)
    BookPlanRow find(@Param("bookId") long bookId, @Param("planId") long planId);

    @Select(PLAN_QUERY + " FOR UPDATE OF p")
    BookPlanRow lock(@Param("bookId") long bookId, @Param("planId") long planId);

    @Update("""
            UPDATE book_creation_plan SET status='DRAFT', story_plan=CAST(#{outline} AS jsonb),
                version=version+1, updated_at=CURRENT_TIMESTAMP
            WHERE id=#{planId} AND status=#{expectedStatus} AND version=#{version}
            """)
    int saveDraft(@Param("planId") long planId, @Param("version") long version,
                  @Param("expectedStatus") String expectedStatus, @Param("outline") String outline);

    @Delete("DELETE FROM book_creation_plan_chapter WHERE plan_id=#{planId}")
    int clearCards(@Param("planId") long planId);

    @Insert("""
            INSERT INTO book_creation_plan_chapter (plan_id, chapter_key, ordinal, target_words, card)
            VALUES (#{planId}, CAST(#{chapterKey} AS uuid), #{ordinal}, #{words}, CAST(#{card} AS jsonb))
            """)
    int insertCard(@Param("planId") long planId, @Param("chapterKey") String chapterKey,
                   @Param("ordinal") int ordinal, @Param("words") int words, @Param("card") String card);

    @Update("""
            UPDATE book_creation_plan SET status='CONFIRMED', version=version+1,
                continuation=CAST(#{continuation} AS jsonb), updated_at=CURRENT_TIMESTAMP
            WHERE id=#{planId} AND status='DRAFT' AND version=#{version}
            """)
    int confirm(@Param("planId") long planId, @Param("version") long version,
                @Param("continuation") String continuation);

    @Update("""
            UPDATE book_creation_plan_chapter c
            SET bound_draft_id=d.id, bound_content_revision=d.content_revision
            FROM book_creation_plan p, create_book d
            WHERE p.id=#{planId} AND c.plan_id=p.id AND c.ordinal=#{ordinal}
              AND d.id=#{draftId} AND d.book_id=p.book_id AND d.number=c.ordinal AND d.content_revision=#{revision}
            """)
    int bindPlaceholder(@Param("planId") long planId, @Param("ordinal") int ordinal,
                        @Param("draftId") long draftId, @Param("revision") long revision);

    @Update("""
            UPDATE book_creation_plan SET status='FAILED', failure=#{reason},
                version=version+1, updated_at=CURRENT_TIMESTAMP
            WHERE id=#{planId} AND status='GENERATING'
            """)
    int fail(@Param("planId") long planId, @Param("reason") String reason);
}
