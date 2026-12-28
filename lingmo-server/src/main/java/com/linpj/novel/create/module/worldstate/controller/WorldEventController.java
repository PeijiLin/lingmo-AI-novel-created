package com.linpj.novel.create.module.worldstate.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.module.book.mapper.CharacterCardsMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.worldstate.pojo.WorldEventVo;
import com.linpj.novel.create.module.book.pojo.CharacterCards;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.worldstate.pojo.NovelEventTimeline;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 事件时间图只读接口（P2 切片 B）。后端不写入，读取 {@code novel_event_timeline} 账本。
 * 路径：context-path /api + /world → 浏览器实际 /api/api/world/*。
 */
@RestController
@RequestMapping("/world")
public class WorldEventController {

    /** 事件时间线服务 */
    private final EventTimelineService eventTimelineService;
    /** 创建书籍映射器 */
    private final CreateBookMapper createBookMapper;
    /** 角色卡片映射器 */
    private final CharacterCardsMapper characterCardsMapper;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public WorldEventController(EventTimelineService eventTimelineService,
                               CreateBookMapper createBookMapper,
                               CharacterCardsMapper characterCardsMapper,
                               BookOwnershipService ownership) {
        this.eventTimelineService = eventTimelineService;
        this.createBookMapper = createBookMapper;
        this.characterCardsMapper = characterCardsMapper;
        this.ownership = ownership;
    }

    /** 事件 */
    @GetMapping("/{bookId}/events")
    public BaseResponse<List<WorldEventVo>> events(@PathVariable Long bookId) {
        // 世界状态账本属作者创作内容：仅作品作者可读（前端唯一调用方为 WikiView）
        ownership.requireOwnedBook(bookId);
        List<NovelEventTimeline> rows = eventTimelineService.list(
                new LambdaQueryWrapper<NovelEventTimeline>()
                        .eq(NovelEventTimeline::getBookId, bookId)
                        .orderByAsc(NovelEventTimeline::getChapterId)
                        .orderByAsc(NovelEventTimeline::getSceneNo)
                        .orderByAsc(NovelEventTimeline::getId));

        Map<Long, Integer> chapterNumById = new HashMap<>();
        for (CreateBook chapter : createBookMapper.selectList(
                new LambdaQueryWrapper<CreateBook>().eq(CreateBook::getBookId, bookId))) {
            if (chapter.getId() != null) {
                chapterNumById.put(chapter.getId(), chapter.getNumber());
            }
        }

        // 参与者展示名：角色 ID 对读者没有意义，按角色卡映射；缺卡时保留 ID 兜底
        Map<Long, String> nameById = new HashMap<>();
        for (CharacterCards card : characterCardsMapper.selectList(
                new LambdaQueryWrapper<CharacterCards>().eq(CharacterCards::getBookId, bookId))) {
            if (card.getId() != null && card.getName() != null) {
                nameById.put(card.getId(), card.getName());
            }
        }

        List<WorldEventVo> out = rows.stream().map(row -> {
            WorldEventVo vo = new WorldEventVo();
            vo.setId(row.getId());
            Long chapterId = row.getSourceChapter() != null ? row.getSourceChapter() : row.getChapterId();
            vo.setChapterNum(chapterNumById.getOrDefault(chapterId, null));
            vo.setSceneNo(row.getSceneNo());
            vo.setDayIndex(row.getDayIndex());
            vo.setTimeKind(row.getTimeKind());
            vo.setNarrativeMode(row.getNarrativeMode());
            vo.setEventDesc(row.getEventDesc());
            vo.setLocation(row.getLocation());
            Object participants = row.getParticipants();
            if (participants instanceof List<?> list) {
                List<Long> ids = list.stream()
                        .filter(o -> o instanceof Number)
                        .map(o -> ((Number) o).longValue())
                        .collect(Collectors.toList());
                vo.setParticipants(ids);
                vo.setParticipantNames(ids.stream()
                        .map(id -> nameById.getOrDefault(id, "#" + id))
                        .collect(Collectors.toList()));
            } else {
                vo.setParticipants(List.of());
                vo.setParticipantNames(List.of());
            }
            vo.setCausedBy(row.getCausedBy());
            return vo;
        }).collect(Collectors.toList());

        return ResultUtils.success(out);
    }
}
