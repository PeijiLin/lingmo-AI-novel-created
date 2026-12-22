package com.linpj.novel.create.module.creation.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.toolkit.SqlHelper;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanRow;
import com.linpj.novel.create.module.creation.entity.BookCreationPlanChapter;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface BookPlanMapper {
    Long lockBook(@Param("bookId") long bookId);

    long insert(@Param("bookId") long bookId, @Param("sourcePlanId") Long sourcePlanId, @Param("intent") String intent,
                @Param("continuation") String continuation);

    BookPlanRow find(@Param("bookId") long bookId, @Param("planId") long planId);

    record Summary(long id, int revision, String status, Long sourcePlanId, long version,
                   int startOrdinal, int chapterCount, int endOrdinal, java.time.Instant createdAt) {
    }

    List<Summary> list(@Param("bookId") long bookId, @Param("limit") int limit);

    BookPlanRow lock(@Param("bookId") long bookId, @Param("planId") long planId);

    int saveDraft(@Param("planId") long planId, @Param("version") long version,
                  @Param("expectedStatus") String expectedStatus, @Param("outline") String outline);

    /** DRAFT 编辑章节卡后同步意图（章数/总字数/分卷章数）。 */
    int updateIntent(@Param("planId") long planId, @Param("version") long version, @Param("intent") String intent);

    default int clearCards(long planId) {
        LambdaQueryWrapper<BookCreationPlanChapter> wrapper = new LambdaQueryWrapper<BookCreationPlanChapter>()
                .eq(BookCreationPlanChapter::getPlanId, planId);
        return SqlHelper.execute(BookCreationPlanChapter.class, m -> m.delete(wrapper));
    }

    int insertCard(@Param("planId") long planId, @Param("chapterKey") String chapterKey,
                   @Param("ordinal") int ordinal, @Param("words") int words, @Param("card") String card);

    record Volume(long id, String volumeKey, int volumeNo, int startOrdinal, int endOrdinal, Integer targetWords,
                  String goal, String mainConflict, String turn, String endChange, String nextCondition,
                  String summary, String status, long version) {
        @org.apache.ibatis.annotations.AutomapConstructor
        public Volume {}
    }

    int copyCards(@Param("fromPlanId") long fromPlanId, @Param("toPlanId") long toPlanId);

    int insertCardInVolume(@Param("planId") long planId, @Param("chapterKey") String chapterKey,
                           @Param("ordinal") int ordinal, @Param("words") int words, @Param("card") String card,
                           @Param("volumeKey") String volumeKey);

    int clearVolumes(@Param("planId") long planId);

    int insertVolume(@Param("planId") long planId, @Param("volumeKey") String volumeKey,
                     @Param("volumeNo") int volumeNo, @Param("start") int start, @Param("end") int end,
                     @Param("targetWords") Integer targetWords, @Param("goal") String goal,
                     @Param("mainConflict") String mainConflict, @Param("turn") String turn,
                     @Param("endChange") String endChange, @Param("nextCondition") String nextCondition,
                     @Param("summary") String summary, @Param("status") String status);

    List<Volume> listVolumes(@Param("planId") long planId);

    int copyVolumes(@Param("fromPlanId") long fromPlanId, @Param("toPlanId") long toPlanId);

    int copyOutline(@Param("fromPlanId") long fromPlanId, @Param("toPlanId") long toPlanId);

    int deleteCardsRange(@Param("planId") long planId, @Param("from") int from, @Param("to") int to);

    int updateVolume(@Param("planId") long planId, @Param("volumeKey") String volumeKey,
                     @Param("goal") String goal, @Param("mainConflict") String mainConflict,
                     @Param("turn") String turn, @Param("endChange") String endChange,
                     @Param("nextCondition") String nextCondition, @Param("summary") String summary,
                     @Param("status") String status);

    record CardSlot(int ordinal, String chapterKey) {
        @org.apache.ibatis.annotations.AutomapConstructor
        public CardSlot {}
    }

    List<CardSlot> cardSlots(@Param("planId") long planId, @Param("from") int from, @Param("to") int to);

    int deleteCardsFrom(@Param("planId") long planId, @Param("fromOrdinal") int fromOrdinal);

    default BookCreationPlanChapter card(long planId, int ordinal) {
        var wrapper = new LambdaQueryWrapper<BookCreationPlanChapter>()
                .eq(BookCreationPlanChapter::getPlanId, planId)
                .eq(BookCreationPlanChapter::getOrdinal, ordinal);
        return SqlHelper.execute(BookCreationPlanChapter.class, m -> m.selectOne(wrapper));
    }

    int confirm(@Param("planId") long planId, @Param("version") long version,
                @Param("continuation") String continuation);

    int bindPlaceholder(@Param("planId") long planId, @Param("ordinal") int ordinal,
                        @Param("draftId") long draftId, @Param("revision") long revision);

    int fail(@Param("planId") long planId, @Param("reason") String reason);

    /** L6：按规划+章序取章节卡 JSON（运行详情展示提档质量档）。 */
    String cardJson(@Param("planId") long planId, @Param("ordinal") int ordinal);
}
