package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A3.2 任务黑板测试：聚合视图、角色可见裁剪、未采用候选不越层。
 */
class BookBlackboardServiceTest {

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookBlackboardService board = new BookBlackboardService(runs);

    private Run run(long blackboardRevision) {
        // 全参构造（含 successorRunId 与 blackboardRevision）
        return new Run(31L, 8L, 21L, 2L, null, "WORKFLOW", "STANDARD", 1, 3,
                "{}", "{}", "RUNNING", 5L, true, true, null, null, "fp", null, blackboardRevision);
    }

    private Chapter chapter(int ordinal, String status, Long candidateId, String content) {
        return new Chapter("key-" + ordinal, ordinal, status, 1,
                candidateId == null ? null : (long) (100 + ordinal),
                "COMPLETED", null, candidateId, candidateId == null ? null : 900L, content, true, 1000);
    }

    @Test
    void authorSeesFullBoardWithCandidateLayer() {
        when(runs.find(8L, 31L)).thenReturn(run(7));
        when(runs.chapters(31L)).thenReturn(List.of(
                chapter(1, "ADOPTED", 11L, "第一章正文"),
                chapter(2, "READY", 12L, "第二章候选正文"),
                chapter(3, "PENDING", null, null)));

        var board = this.board.read(8L, 31L, BookBlackboardService.ViewerRole.AUTHOR, null);

        assertEquals(7, board.blackboardRevision());
        assertEquals(3, board.chapters().size());
        assertTrue(board.chapters().get(0).adopted());
        assertTrue(board.chapters().get(1).summaryExcerpt().contains("第二章候选正文"));
        assertEquals(null, board.chapters().get(2).summaryExcerpt(), "未生成候选的章节无摘要");
    }

    @Test
    void writerCannotSeeFutureChapters() {
        when(runs.find(8L, 31L)).thenReturn(run(3));
        when(runs.chapters(31L)).thenReturn(List.of(
                chapter(1, "READY", 11L, "第一章"),
                chapter(2, "READY", 12L, "第二章当前章"),
                chapter(3, "PENDING", null, null)));

        var board = this.board.read(8L, 31L, BookBlackboardService.ViewerRole.WRITER, 2);

        assertEquals(2, board.chapters().size(), "未来章（ordinal>当前章）对 Writer 不可见");
        assertEquals(2, board.chapters().get(1).ordinal());
    }

    @Test
    void criticCroppedToCurrentChapterWhileDirectorSeesAll() {
        when(runs.find(8L, 31L)).thenReturn(run(3));
        when(runs.chapters(31L)).thenReturn(List.of(
                chapter(1, "READY", 11L, "第一章"),
                chapter(2, "READY", 12L, "第二章"),
                chapter(3, "READY", 13L, "第三章")));

        assertEquals(2, this.board.read(8L, 31L, BookBlackboardService.ViewerRole.CRITIC, 2).chapters().size());
        assertEquals(3, this.board.read(8L, 31L, BookBlackboardService.ViewerRole.DIRECTOR, 2).chapters().size());
    }

    @Test
    void directorWithoutBoundarySeesEverything() {
        when(runs.find(8L, 31L)).thenReturn(run(1));
        when(runs.chapters(31L)).thenReturn(List.of(
                chapter(1, "READY", 11L, "第一章"),
                chapter(2, "PENDING", null, null)));

        var board = this.board.read(8L, 31L, BookBlackboardService.ViewerRole.DIRECTOR, null);
        assertEquals(2, board.chapters().size());
        assertNotNull(board.chapters().get(0).summaryExcerpt());
        // 候选字数按服务端口径计数
        assertTrue(board.chapters().get(0).actualWords() > 0);
    }

    @Test
    void missingRunRejected() {
        when(runs.find(8L, 31L)).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> board.read(8L, 31L, BookBlackboardService.ViewerRole.AUTHOR, null));
    }

    @Test
    void candidateExcerptIsBounded() {
        when(runs.find(8L, 31L)).thenReturn(run(2));
        when(runs.chapters(31L)).thenReturn(List.of(chapter(1, "READY", 11L, "字".repeat(1200))));

        var excerpt = board.read(8L, 31L, BookBlackboardService.ViewerRole.AUTHOR, null).chapters().get(0)
                .summaryExcerpt();

        assertEquals(400, excerpt.length(), "候选摘要截断到固定长度");
    }

    @Test
    void directorBoardExposesPlanChapterCards() {
        // A7 真实复跑缺口：黑板必须向导演暴露执行章卡（标题/目标/转折/故事时间），否则导演反复向作者要设定
        var plans = mock(com.linpj.novel.create.module.creation.mapper.BookPlanMapper.class);
        var cardRow = new com.linpj.novel.create.module.creation.pojo.BookCreationPlanChapter();
        cardRow.setCard("""
                {"title":"夜班调档","objective":"发现自动调档单","plotTurn":"死亡证明出现","targetWords":1000,"storyTime":"第一天夜"}
                """);
        when(plans.card(21L, 1)).thenReturn(cardRow);
        when(runs.find(8L, 31L)).thenReturn(run(2));
        when(runs.chapters(31L)).thenReturn(List.of(chapter(1, "PENDING", null, null)));

        var directorBoard = new BookBlackboardService(runs, plans)
                .read(8L, 31L, BookBlackboardService.ViewerRole.DIRECTOR, null);
        var row = directorBoard.chapters().get(0);

        assertEquals("夜班调档", row.title());
        assertEquals("发现自动调档单", row.objective());
        assertEquals("死亡证明出现", row.plotTurn());
        assertEquals("第一天夜", row.storyTime());
        assertEquals(1000, row.targetWords());
    }

    @Test
    void writerBoardStillHidesFutureChapterCards() {
        var plans = mock(com.linpj.novel.create.module.creation.mapper.BookPlanMapper.class);
        when(runs.find(8L, 31L)).thenReturn(run(2));
        when(runs.chapters(31L)).thenReturn(List.of(
                chapter(1, "READY", 11L, "第一章"),
                chapter(3, "PENDING", null, null)));

        var writerBoard = new BookBlackboardService(runs, plans)
                .read(8L, 31L, BookBlackboardService.ViewerRole.WRITER, 1);

        assertEquals(1, writerBoard.chapters().size(), "未来章（含其章卡）对 Writer 不可见");
    }

    @Test
    void directorBoardParsesMapCardFromJsonbTypeHandler() {
        var plans = mock(com.linpj.novel.create.module.creation.mapper.BookPlanMapper.class);
        var cardRow = new com.linpj.novel.create.module.creation.pojo.BookCreationPlanChapter();
        var mapCard = new java.util.LinkedHashMap<String, Object>();
        mapCard.put("title", "雨夜孤灯与无名目录");
        mapCard.put("objective", "建立雨夜孤灯旧书局的封闭氛围，交代掌柜独守书局与无名目录册的来历");
        mapCard.put("plotTurn", "第一本书在无人翻动时自行续写结局：字迹未干");
        mapCard.put("targetWords", 800);
        mapCard.put("storyTime", "雨夜，亥时");
        cardRow.setCard(mapCard);
        when(plans.card(21L, 1)).thenReturn(cardRow);
        when(runs.find(8L, 31L)).thenReturn(run(2));
        when(runs.chapters(31L)).thenReturn(List.of(chapter(1, "PENDING", null, null)));

        var directorBoard = new BookBlackboardService(runs, plans)
                .read(8L, 31L, BookBlackboardService.ViewerRole.DIRECTOR, null);
        var row = directorBoard.chapters().get(0);

        assertEquals("雨夜孤灯与无名目录", row.title());
        assertEquals("建立雨夜孤灯旧书局的封闭氛围，交代掌柜独守书局与无名目录册的来历", row.objective());
        assertEquals("第一本书在无人翻动时自行续写结局：字迹未干", row.plotTurn());
        assertEquals("雨夜，亥时", row.storyTime());
        assertEquals(800, row.targetWords());
        assertEquals(1, row.cardRevision());
    }

    @Test
    void directorBoardPrefersRefinedExecutionCardAndExposesRevision() {
        var plans = mock(com.linpj.novel.create.module.creation.mapper.BookPlanMapper.class);
        var executionCards = mock(com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.class);
        when(plans.cardJson(21L, 1)).thenReturn("""
                {"title":"原版标题","objective":"原版目标","plotTurn":"原版转折","targetWords":800,"storyTime":"雨夜"}
                """);
        when(executionCards.latestCard(31L, "key-1")).thenReturn(
                new com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper.Card(2, """
                        {"title":"细化后标题","objective":"细化后目标","plotTurn":"细化后转折","targetWords":1200,"storyTime":"子夜"}
                        """));
        when(runs.find(8L, 31L)).thenReturn(run(3));
        when(runs.chapters(31L)).thenReturn(List.of(chapter(1, "PENDING", null, null)));

        var directorBoard = new BookBlackboardService(runs, plans, executionCards)
                .read(8L, 31L, BookBlackboardService.ViewerRole.DIRECTOR, null);
        var row = directorBoard.chapters().get(0);

        assertEquals("细化后标题", row.title());
        assertEquals("细化后目标", row.objective());
        assertEquals("细化后转折", row.plotTurn());
        assertEquals("子夜", row.storyTime());
        assertEquals(1200, row.targetWords());
        assertEquals(2, row.cardRevision(), "细化后的执行章卡版本号应透出给导演，避免重复 REFINE_CHAPTER");
    }
}
