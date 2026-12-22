package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.entity.BookCreationRunItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.UUID;

@Mapper
public interface BookAdoptionMapper {
    record Receipt(String fingerprint, String result) {}

    Receipt receipt(@Param("runId") long runId, @Param("version") long version);

    int record(@Param("runId") long runId, @Param("version") long version,
               @Param("fingerprint") String fingerprint, @Param("result") String result);

    int fillPlaceholder(@Param("bookId") long bookId, @Param("draftId") long draftId, @Param("ordinal") int ordinal,
                        @Param("expectedRevision") long expectedRevision, @Param("document") String document,
                        @Param("words") int words);

    Long insertDraft(@Param("bookId") long bookId, @Param("ordinal") int ordinal, @Param("authorId") long authorId,
                     @Param("title") String title, @Param("document") String document, @Param("words") int words);

    Long insertSettlement(@Param("bookId") long bookId, @Param("runId") long runId, @Param("ordinal") int ordinal,
                          @Param("candidateId") long candidateId, @Param("draftId") long draftId,
                          @Param("revision") long revision, @Param("document") String document,
                          @Param("operatorId") long operatorId);

    default int markAdopted(long runId, String chapterKey, long candidateId, int revision) {
        LambdaUpdateWrapper<BookCreationRunItem> wrapper = new LambdaUpdateWrapper<BookCreationRunItem>()
                .set(BookCreationRunItem::getStatus, "ADOPTED")
                .eq(BookCreationRunItem::getRunId, runId)
                .eq(BookCreationRunItem::getChapterKey, UUID.fromString(chapterKey))
                .eq(BookCreationRunItem::getStatus, "READY")
                .eq(BookCreationRunItem::getCurrentCandidateId, candidateId)
                .eq(BookCreationRunItem::getAttempt, revision);
        return SqlHelper.execute(BookCreationRunItem.class, m -> m.update(null, wrapper));
    }
}
