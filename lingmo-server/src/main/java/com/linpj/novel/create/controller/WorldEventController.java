package com.linpj.novel.create.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.WorldEventVo;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.entity.NovelEventTimeline;
import com.linpj.novel.create.worldstate.EventTimelineService;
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

    private final EventTimelineService eventTimelineService;
    private final CreateBookMapper createBookMapper;

    public WorldEventController(EventTimelineService eventTimelineService,
                               CreateBookMapper createBookMapper) {
        this.eventTimelineService = eventTimelineService;
        this.createBookMapper = createBookMapper;
    }

    @GetMapping("/{bookId}/events")
    public BaseResponse<List<WorldEventVo>> events(@PathVariable Long bookId) {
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
                vo.setParticipants(list.stream()
                        .filter(o -> o instanceof Number)
                        .map(o -> ((Number) o).longValue())
                        .collect(Collectors.toList()));
            } else {
                vo.setParticipants(List.of());
            }
            vo.setCausedBy(row.getCausedBy());
            return vo;
        }).collect(Collectors.toList());

        return ResultUtils.success(out);
    }
}
