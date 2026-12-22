package com.linpj.novel.create.module.worldstate.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.module.book.mapper.CharacterCardsMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.worldstate.vo.WorldEventVo;
import com.linpj.novel.create.module.book.entity.CharacterCards;
import com.linpj.novel.create.module.book.entity.CreateBook;
import com.linpj.novel.create.module.worldstate.entity.NovelEventTimeline;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WorldEventControllerTest {

    @Mock private EventTimelineService eventTimelineService;
    @Mock private CreateBookMapper createBookMapper;
    @Mock private CharacterCardsMapper characterCardsMapper;
    @Mock private BookOwnershipService ownership;

    private WorldEventController controller;

    @BeforeEach
    void setUp() {
        controller = new WorldEventController(eventTimelineService, createBookMapper, characterCardsMapper, ownership);
    }

    @Test
    void eventsSortedAndMapped() {
        NovelEventTimeline e1 = new NovelEventTimeline();
        e1.setId(1L);
        e1.setBookId(2L);
        e1.setChapterId(101L);
        e1.setSourceChapter(101L);
        e1.setDayIndex(3);
        e1.setTimeKind("RELATIVE_RESOLVED");
        e1.setNarrativeMode("NORMAL");
        e1.setEventDesc("甲论剑");
        e1.setLocation("青云山");
        e1.setParticipants(List.of(201L));
        e1.setCausedBy(null);

        NovelEventTimeline e2 = new NovelEventTimeline();
        e2.setId(2L);
        e2.setBookId(2L);
        e2.setChapterId(102L);
        e2.setSourceChapter(102L);
        e2.setDayIndex(null);
        e2.setTimeKind("UNKNOWN");
        e2.setNarrativeMode("DREAM");
        e2.setEventDesc("乙梦中");
        e2.setLocation(null);
        e2.setParticipants(null);
        e2.setCausedBy(1L);

        when(eventTimelineService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(e1, e2));

        CreateBook c1 = new CreateBook();
        c1.setId(101L);
        c1.setBookId(2L);
        c1.setNumber(1);
        CreateBook c2 = new CreateBook();
        c2.setId(102L);
        c2.setBookId(2L);
        c2.setNumber(2);
        when(createBookMapper.selectList(any())).thenReturn(List.of(c1, c2));

        CharacterCards card = new CharacterCards();
        card.setId(201L);
        card.setBookId(2L);
        card.setName("林澈");
        when(characterCardsMapper.selectList(any())).thenReturn(List.of(card));

        BaseResponse<List<WorldEventVo>> resp = controller.events(2L);
        List<WorldEventVo> data = resp.getData();
        assertEquals(2, data.size());
        assertEquals(1, data.get(0).getChapterNum());
        assertEquals(3, data.get(0).getDayIndex());
        assertEquals(List.of(201L), data.get(0).getParticipants());
        assertEquals(List.of("林澈"), data.get(0).getParticipantNames());
        assertEquals(2, data.get(1).getChapterNum());
        assertEquals(null, data.get(1).getDayIndex());
        assertEquals(List.of(), data.get(1).getParticipantNames());
        assertEquals(1L, data.get(1).getCausedBy());
    }

    @Test
    void emptyBook() {
        when(eventTimelineService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        when(createBookMapper.selectList(any())).thenReturn(List.of());
        when(characterCardsMapper.selectList(any())).thenReturn(List.of());
        BaseResponse<List<WorldEventVo>> resp = controller.events(2L);
        assertTrue(resp.getData().isEmpty());
    }
}
