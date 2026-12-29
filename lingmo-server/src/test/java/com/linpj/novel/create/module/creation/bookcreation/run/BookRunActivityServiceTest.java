package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.ActiveCallRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.CanonRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.CurrentRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.DecisionRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.ProgressRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.SettlementRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.StageRow;
import com.linpj.novel.create.module.creation.mapper.BookRunActivityMapper.ToolRow;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookRunActivityServiceTest {
    private static final long BOOK_ID = 8;
    private static final long RUN_ID = 31;
    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    private final BookCreationRunMapper runs = mock(BookCreationRunMapper.class);
    private final BookRunActivityMapper activity = mock(BookRunActivityMapper.class);
    private final BookRunActivityService service = new BookRunActivityService(runs, activity);

    @Test
    void aggregatesCurrentProgressAndAllEventKinds() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("RUNNING", null));
        when(activity.progress(RUN_ID)).thenReturn(new ProgressRow(2, 1, 1, 8, 12));
        when(activity.current(RUN_ID)).thenReturn(new CurrentRow(5, "k5", "RUNNING", 71L, "RUNNING",
                "WRITING", 2, NOW));
        when(activity.activeModelCall(RUN_ID)).thenReturn(new ActiveCallRow("WRITER", 3000L, NOW));
        when(activity.stageEvents(RUN_ID, 50)).thenReturn(List.of(
                new StageRow(1, "WRITING", 2, 1200L, 1500L, NOW, 5, "k5")));
        when(activity.toolEvents(RUN_ID, 50)).thenReturn(List.of(
                new ToolRow(2, "wiki_get", true, 8L, "DIRECTOR:71", NOW, 5, "k5")));
        when(activity.decisionEvents(RUN_ID, 50)).thenReturn(List.of(
                new DecisionRow(3, "GENERATE_NEXT", "推进下一章", "EXECUTED", NOW, 5, "k5", null, null)));
        when(activity.settlementEvents(BOOK_ID, 1, 12, 50)).thenReturn(List.of(
                new SettlementRow(4, 5, "DONE", "DONE", "PENDING", NOW)));
        when(activity.canonEvents(RUN_ID, 50)).thenReturn(List.of(
                new CanonRow(5, "k5", 5, "[{\"id\":12,\"title\":\"沈砚\",\"version\":3}]", 4, NOW)));

        var vo = service.get(BOOK_ID, RUN_ID, 50, null);

        assertEquals("RUNNING", vo.current().runStatus());
        assertEquals(5, vo.current().chapterOrdinal());
        assertEquals("WRITING", vo.current().stage());
        assertEquals(2, vo.current().round());
        assertEquals("WRITER", vo.current().node());
        assertNotNull(vo.current().activeModelCall());
        assertEquals(3000L, vo.current().activeModelCall().reservedTokens());
        assertEquals(2, vo.progress().adopted());
        assertEquals(12, vo.progress().total());
        assertEquals(5, vo.events().size());

        var stage = vo.events().stream().filter(e -> "STAGE".equals(e.kind())).findFirst().orElseThrow();
        assertEquals("写作第 2 轮完成", stage.label());
        assertEquals(5, stage.chapterOrdinal());

        var tool = vo.events().stream().filter(e -> "TOOL".equals(e.kind())).findFirst().orElseThrow();
        assertEquals("查询正典页", tool.label());
        assertEquals("wiki_get", tool.data().get("tool"));

        var decision = vo.events().stream().filter(e -> "DECISION".equals(e.kind())).findFirst().orElseThrow();
        assertEquals("生成下一章", decision.label());

        var settlement = vo.events().stream().filter(e -> "SETTLEMENT".equals(e.kind())).findFirst().orElseThrow();
        assertEquals("第 5 章正典结算", settlement.label());
        assertEquals("PENDING", settlement.data().get("wiki"));

        var canon = vo.events().stream().filter(e -> "CANON".equals(e.kind())).findFirst().orElseThrow();
        assertEquals("参考正典 1 页 / 证据 4 条", canon.label());
        @SuppressWarnings("unchecked")
        var pages = (List<java.util.Map<String, Object>>) canon.data().get("pages");
        assertEquals(1, pages.size());
        assertEquals("沈砚", pages.get(0).get("title"));
    }

    @Test
    void chapterFilterKeepsOnlyThatChapterEvents() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("RUNNING", null));
        when(activity.current(RUN_ID)).thenReturn(null);
        when(activity.stageEvents(RUN_ID, 50)).thenReturn(List.of(
                new StageRow(1, "WRITING", 1, 100L, 10L, NOW, 5, "k5"),
                new StageRow(2, "WRITING", 1, 100L, 10L, NOW, 6, "k6")));
        when(activity.toolEvents(RUN_ID, 50)).thenReturn(List.of());
        when(activity.decisionEvents(RUN_ID, 50)).thenReturn(List.of());
        when(activity.settlementEvents(BOOK_ID, 1, 12, 50)).thenReturn(List.of());
        when(activity.canonEvents(RUN_ID, 50)).thenReturn(List.of());

        var vo = service.get(BOOK_ID, RUN_ID, 50, 6);

        assertEquals(1, vo.events().size());
        assertEquals(6, vo.events().get(0).chapterOrdinal());
        assertNull(vo.current().chapterOrdinal());
    }

    @Test
    void waitingRunWithoutCurrentItemStillReturnsRunState() {
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(run("WAITING_CONFIRMATION", "TRIAL"));
        when(activity.current(RUN_ID)).thenReturn(null);
        when(activity.stageEvents(RUN_ID, 50)).thenReturn(List.of());
        when(activity.toolEvents(RUN_ID, 50)).thenReturn(List.of());
        when(activity.decisionEvents(RUN_ID, 50)).thenReturn(List.of());
        when(activity.settlementEvents(BOOK_ID, 1, 12, 50)).thenReturn(List.of());
        when(activity.canonEvents(RUN_ID, 50)).thenReturn(List.of());

        var vo = service.get(BOOK_ID, RUN_ID, 50, null);

        assertEquals("TRIAL", vo.current().waitingReason());
        assertNull(vo.current().chapterOrdinal());
        assertEquals(0, vo.progress().total());
        assertEquals(0, vo.events().size());
    }

    @Test
    void rejectsInvalidLimitAndMissingRun() {
        assertThrows(BusinessException.class, () -> service.get(BOOK_ID, RUN_ID, 0, null));
        when(runs.find(BOOK_ID, RUN_ID)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.get(BOOK_ID, RUN_ID, 50, null));
    }

    @Test
    void labelsCoverUnknownValues() {
        assertEquals("准备中", BookRunActivityService.stageLabel(null, null));
        assertEquals("写作完成", BookRunActivityService.stageLabel("WRITING", 0));
        assertEquals("custom.tool", BookRunActivityService.toolLabel("custom.tool"));
        assertEquals("查询正典页", BookRunActivityService.toolLabel("wiki.get"));
        assertEquals("查询正典页", BookRunActivityService.toolLabel("wiki_get"));
        assertEquals("CUSTOM_ACTION", BookRunActivityService.decisionLabel("CUSTOM_ACTION"));
        assertEquals("POLISHER", BookRunActivityService.roleOf("POLISHING"));
    }

    private static Run run(String status, String waitingReason) {
        return new Run(RUN_ID, BOOK_ID, 7L, 2L, null, "WORKFLOW", "STANDARD", 1, 12,
                "{}", "{}", status, 3L, true, false, waitingReason, null, "fingerprint");
    }
}
