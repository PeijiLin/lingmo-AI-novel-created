package com.linpj.novel.create.mapper.novel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.pojo.entity.BookChapterWorkingCopy;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.UUID;

@Mapper
public interface BookChapterWorkingCopyMapper extends BaseMapper<BookChapterWorkingCopy> {

    BookChapterWorkingCopy find(@Param("runId") long runId, @Param("chapterKey") UUID chapterKey);

    /** 乐观锁更新：仅当 working_revision 仍等于 expectedRevision 时写入并递增。 */
    int updateContent(@Param("runId") long runId,
                      @Param("chapterKey") UUID chapterKey,
                      @Param("expectedRevision") long expectedRevision,
                      @Param("content") String content,
                      @Param("wordCount") int wordCount,
                      @Param("userId") Long userId);

    /** 作者裁定后接受当前正文：把审校标记为与当前工作版本一致。 */
    int markReviewed(@Param("runId") long runId, @Param("chapterKey") UUID chapterKey,
                     @Param("revision") long revision);

    /** 重新审校开始：仅当前版本可置 RUNNING。 */
    int markReviewRunning(@Param("runId") long runId, @Param("chapterKey") UUID chapterKey,
                          @Param("revision") long revision);

    /** 重新审校完成：写入报告并把审校标记为与当前工作版本一致。 */
    int saveReview(@Param("runId") long runId, @Param("chapterKey") UUID chapterKey,
                   @Param("revision") long revision, @Param("reviewReport") String reviewReport,
                   @Param("userId") Long userId);

    /** 重新审校失败：恢复 STALE，允许再次发起。 */
    int failReview(@Param("runId") long runId, @Param("chapterKey") UUID chapterKey,
                   @Param("revision") long revision);
}
