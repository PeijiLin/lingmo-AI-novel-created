package com.linpj.novel.create.module.worldstate.rule;

import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.PriorDraft;
import com.linpj.novel.create.common.config.properties.PipelineRulesProperties;
import com.linpj.novel.create.module.book.mapper.BookChapterMapper;
import com.linpj.novel.create.module.book.entity.BookChapter;
import com.linpj.novel.create.module.worldstate.entity.NovelEventTimeline;
import com.linpj.novel.create.module.creation.pipeline.model.AliveStatus;
import com.linpj.novel.create.module.book.vo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService.LocationFact;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;

class BookRuleFactsReaderTest {
    @Test
    void boundsLedgerFactsByVerifiedDraftIdentityAndPublicationRevision() {
        var publications = mock(BookChapterMapper.class);
        var cards = mock(CharacterCardsService.class);
        var states = mock(CharacterStateService.class);
        var events = mock(EventTimelineService.class);
        var reader = new BookRuleFactsReader(publications, cards, states, mock(CharacterRelationshipsService.class),
                mock(PlotThreadService.class), events, mock(RuleExemptionService.class), new PipelineRulesProperties());
        var prior = new PriorDraft(10L, 1, 3L, "第一章", "正文");
        var newer = new PriorDraft(11L, 2, 4L, "第二章", "修订正文");
        // The publication ID of chapter one happens to equal a later draft ID.
        when(publications.selectList(any())).thenReturn(List.of(publication(90L, prior, 3L), publication(91L, newer, 2L)));
        when(cards.getCharacterCardsByProjectId(8L)).thenReturn(List.of(card(1L), card(2L), card(3L)));
        when(states.findLocations(8L, List.of(1L, 2L, 3L))).thenReturn(Map.of(
                1L, new LocationFact("先前位置", 10L), 2L, new LocationFact("后续位置", 90L),
                3L, new LocationFact("过期位置", 11L)));
        when(states.findAliveStatuses(8L, List.of(1L))).thenReturn(Map.of(1L, AliveStatus.UNKNOWN));
        when(events.timelineOf(8L)).thenReturn(List.of(event(10L), event(90L), event(11L)));

        var facts = reader.read(8L, 3, List.of(prior, newer), List.of());

        assertEquals(Map.of(10L, 1), facts.chapterNumbers());
        assertEquals(Map.of(1L, new LocationFact("先前位置", 10L)), facts.locations());
        assertEquals(List.of(10L), facts.timeline().stream().map(NovelEventTimeline::getChapterId).toList());
        verify(states).findHeldItemNames(8L, List.of(1L));
    }

    private static CharacterCardsVo card(long id) {
        var card = new CharacterCardsVo();
        card.setId(id);
        card.setName("角色 " + id);
        return card;
    }

    private static BookChapter publication(long id, PriorDraft draft, long sourceRevision) {
        var row = new BookChapter();
        row.setId(id);
        row.setBookId(8L);
        row.setChapterNum(draft.ordinal());
        row.setSourceDraftId(draft.id());
        row.setSourceContentRevision(sourceRevision);
        return row;
    }

    private static NovelEventTimeline event(long draftId) {
        var event = new NovelEventTimeline();
        event.setChapterId(draftId);
        return event;
    }
}
