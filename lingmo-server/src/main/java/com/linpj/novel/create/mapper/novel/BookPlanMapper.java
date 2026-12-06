package com.linpj.novel.create.mapper.novel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.toolkit.Db;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.bookcreation.BookPlanRow;
import com.linpj.novel.create.pojo.entity.BookCreationPlanChapter;
import org.apache.ibatis.annotations.Param;

public interface BookPlanMapper {
    Long lockBook(@Param("bookId") long bookId);

    long insert(@Param("bookId") long bookId, @Param("sourcePlanId") Long sourcePlanId, @Param("intent") String intent,
                @Param("continuation") String continuation);

    BookPlanRow find(@Param("bookId") long bookId, @Param("planId") long planId);

    BookPlanRow lock(@Param("bookId") long bookId, @Param("planId") long planId);

    int saveDraft(@Param("planId") long planId, @Param("version") long version,
                  @Param("expectedStatus") String expectedStatus, @Param("outline") String outline);

    default int clearCards(long planId) {
        LambdaQueryWrapper<BookCreationPlanChapter> wrapper = new LambdaQueryWrapper<BookCreationPlanChapter>()
                .eq(BookCreationPlanChapter::getPlanId, planId);
        return SqlHelper.execute(BookCreationPlanChapter.class, m -> m.delete(wrapper));
    }

    int insertCard(@Param("planId") long planId, @Param("chapterKey") String chapterKey,
                   @Param("ordinal") int ordinal, @Param("words") int words, @Param("card") String card);

    int copyCards(@Param("fromPlanId") long fromPlanId, @Param("toPlanId") long toPlanId);

    int deleteCardsFrom(@Param("planId") long planId, @Param("fromOrdinal") int fromOrdinal);

    default BookCreationPlanChapter card(long planId, int ordinal) {
        return Db.getOne(new LambdaQueryWrapper<BookCreationPlanChapter>()
                .eq(BookCreationPlanChapter::getPlanId, planId)
                .eq(BookCreationPlanChapter::getOrdinal, ordinal));
    }

    int confirm(@Param("planId") long planId, @Param("version") long version,
                @Param("continuation") String continuation);

    int bindPlaceholder(@Param("planId") long planId, @Param("ordinal") int ordinal,
                        @Param("draftId") long draftId, @Param("revision") long revision);

    int fail(@Param("planId") long planId, @Param("reason") String reason);
}
