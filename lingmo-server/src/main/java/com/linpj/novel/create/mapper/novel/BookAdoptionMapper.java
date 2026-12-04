package com.linpj.novel.create.mapper.novel;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface BookAdoptionMapper {
    record Receipt(String fingerprint, String result) {}

    @Select("""
            SELECT command_fingerprint AS fingerprint, adoption_result::text AS result
            FROM book_creation_run_command WHERE run_id=#{runId} AND expected_version=#{version}
            """)
    Receipt receipt(@Param("runId") long runId, @Param("version") long version);

    @Insert("""
            INSERT INTO book_creation_run_command(run_id,expected_version,command_fingerprint,adoption_result)
            VALUES(#{runId},#{version},#{fingerprint},CAST(#{result} AS jsonb))
            """)
    int record(@Param("runId") long runId, @Param("version") long version,
               @Param("fingerprint") String fingerprint, @Param("result") String result);

    @Update("""
            UPDATE create_book SET content=CAST(#{document} AS jsonb),word_count=#{words},
                content_revision=content_revision+1,updated_time=clock_timestamp()
            WHERE id=#{draftId} AND book_id=#{bookId} AND number=#{ordinal} AND content_revision=#{expectedRevision}
            """)
    int fillPlaceholder(@Param("bookId") long bookId, @Param("draftId") long draftId, @Param("ordinal") int ordinal,
                        @Param("expectedRevision") long expectedRevision, @Param("document") String document,
                        @Param("words") int words);

    @Select(value = """
            INSERT INTO create_book(book_id,number,author_id,title,content,word_count,content_revision)
            VALUES(#{bookId},#{ordinal},#{authorId},#{title},CAST(#{document} AS jsonb),#{words},1)
            ON CONFLICT (book_id,number) DO NOTHING RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long insertDraft(@Param("bookId") long bookId, @Param("ordinal") int ordinal, @Param("authorId") long authorId,
                     @Param("title") String title, @Param("document") String document, @Param("words") int words);

    @Select(value = """
            INSERT INTO chapter_settlement(chapter_id,content_revision,book_id,ordinal,candidate_id,content_snapshot,
                                           extraction,adopted_by_user_id)
            SELECT #{draftId},#{revision},#{bookId},#{ordinal},ca.id,CAST(#{document} AS jsonb),ca.continuity,#{operatorId}
            FROM book_creation_candidate ca JOIN book_creation_run_item i ON i.run_id=ca.run_id
                AND i.chapter_key=ca.chapter_key AND i.current_candidate_id=ca.id
                AND i.execution_task_id=ca.task_id AND i.attempt=ca.revision
            JOIN book_creation_run r ON r.id=i.run_id AND r.book_id=#{bookId}
            WHERE r.id=#{runId} AND ca.id=#{candidateId} AND i.status='READY' AND ca.continuity->>'schemaVersion'='1'
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Long insertSettlement(@Param("bookId") long bookId, @Param("runId") long runId, @Param("ordinal") int ordinal,
                          @Param("candidateId") long candidateId, @Param("draftId") long draftId,
                          @Param("revision") long revision, @Param("document") String document,
                          @Param("operatorId") long operatorId);

    @Update("""
            UPDATE book_creation_run_item SET status='ADOPTED'
            WHERE run_id=#{runId} AND chapter_key=CAST(#{chapterKey} AS uuid) AND status='READY'
              AND current_candidate_id=#{candidateId} AND attempt=#{revision}
            """)
    int markAdopted(@Param("runId") long runId, @Param("chapterKey") String chapterKey,
                    @Param("candidateId") long candidateId, @Param("revision") int revision);
}
