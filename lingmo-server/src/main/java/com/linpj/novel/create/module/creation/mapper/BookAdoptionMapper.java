package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.UUID;

/** 书籍采纳数据访问接口 */
@Mapper
public interface BookAdoptionMapper {
    record Receipt(String fingerprint, String result) {}

    /** 回执 */
    Receipt receipt(@Param("runId") long runId, @Param("version") long version);

    /** 记录 */
    int record(@Param("runId") long runId, @Param("version") long version,
               @Param("fingerprint") String fingerprint, @Param("result") String result);

    /** fill占位符 */
    int fillPlaceholder(@Param("bookId") long bookId, @Param("draftId") long draftId, @Param("ordinal") int ordinal,
                        @Param("expectedRevision") long expectedRevision, @Param("document") String document,
                        @Param("words") int words);

    /** 插入草稿 */
    Long insertDraft(@Param("bookId") long bookId, @Param("ordinal") int ordinal, @Param("authorId") long authorId,
                     @Param("title") String title, @Param("document") String document, @Param("words") int words);

    /** 插入结算 */
    Long insertSettlement(@Param("bookId") long bookId, @Param("runId") long runId, @Param("ordinal") int ordinal,
                          @Param("candidateId") long candidateId, @Param("draftId") long draftId,
                          @Param("revision") long revision, @Param("document") String document,
                          @Param("operatorId") long operatorId);

    /** 标记已采纳 */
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
