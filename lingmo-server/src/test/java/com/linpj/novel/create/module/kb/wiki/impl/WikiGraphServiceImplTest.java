package com.linpj.novel.create.module.kb.wiki.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiEdgeMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiPageMapper;
import com.linpj.novel.create.module.book.entity.CharacterRelationships;
import com.linpj.novel.create.module.book.entity.CreateBook;
import com.linpj.novel.create.module.kb.entity.NovelWikiEdge;
import com.linpj.novel.create.module.kb.entity.NovelWikiPage;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S3：图谱节点过滤与 Wiki 边 / 角色关系边合并去重 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WikiGraphServiceImplTest {

    @Mock private NovelWikiPageMapper pageMapper;
    @Mock private NovelWikiEdgeMapper edgeMapper;
    @Mock private CharacterRelationshipsService relationshipsService;
    @Mock private CreateBookMapper createBookMapper;

    private WikiGraphServiceImpl service;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                NovelWikiPage.class);
    }

    @BeforeEach
    void setUp() {
        service = new WikiGraphServiceImpl(pageMapper, edgeMapper, relationshipsService, createBookMapper);
    }

    private NovelWikiPage page(Long id, String type, Long entityId, String status) {
        NovelWikiPage p = new NovelWikiPage();
        p.setId(id);
        p.setBookId(1L);
        p.setEntityType(type);
        p.setEntityId(entityId);
        p.setTitle("页" + id);
        p.setStatus(status);
        return p;
    }

    private CharacterRelationships relation(Long from, Long to, String type) {
        CharacterRelationships r = new CharacterRelationships();
        r.setBookId(1L);
        r.setFromCharacterId(from);
        r.setToCharacterId(to);
        r.setRelationshipType(type);
        return r;
    }

    @Test
    void 默认只取CANON节点且按当前章号合并关系边() {
        List<com.linpj.novel.create.module.kb.entity.NovelWikiPage> canonPages = List.of(
                page(1L, "CHARACTER", 10L, "CANON"),
                page(2L, "CHARACTER", 11L, "CANON"),
                page(3L, "LOCATION", null, "CANON"));
        // mock 不会真的执行 SQL：用 wrapper 片段模拟"只查 CANON"的过滤效果
        when(pageMapper.selectList(any())).thenAnswer(invocation ->
                invocation.getArgument(0, com.baomidou.mybatisplus.core.conditions.Wrapper.class)
                        .getSqlSegment().contains("status") ? canonPages : List.of());
        NovelWikiEdge wikiEdge = new NovelWikiEdge();
        wikiEdge.setBookId(1L);
        wikiEdge.setFromPageId(1L);
        wikiEdge.setToPageId(2L);
        wikiEdge.setRelationType("MENTOR");
        wikiEdge.setStatus("ACTIVE");
        when(edgeMapper.selectList(any())).thenReturn(List.of(wikiEdge));
        CreateBook last = new CreateBook();
        last.setNumber(3);
        when(createBookMapper.selectOne(any())).thenReturn(last);
        when(relationshipsService.listActive(1L, 3)).thenReturn(List.of(
                relation(10L, 11L, "MENTOR"),   // 同键：被 Wiki 边去重
                relation(11L, 10L, "ALLY"),     // 新边
                relation(10L, 99L, "FAMILY"))); // 无对应页：跳过

        Map<String, Object> graph = service.graph(1L, null, false);

        assertEquals(3, ((List<?>) graph.get("nodes")).size());
        List<?> edges = (List<?>) graph.get("edges");
        assertEquals(2, edges.size());
        assertEquals("WIKI", ((Map<?, ?>) edges.get(0)).get("source"));
        assertEquals("RELATIONSHIP", ((Map<?, ?>) edges.get(1)).get("source"));
        verify(relationshipsService).listActive(1L, 3);
    }

    @Test
    void includeDraft时草稿节点进入图谱() {
        when(pageMapper.selectList(any())).thenReturn(List.of(
                page(1L, "CHARACTER", 10L, "CANON"),
                page(4L, "ITEM", null, "DRAFT")));
        when(edgeMapper.selectList(any())).thenReturn(List.of());
        when(relationshipsService.listActive(any(), any())).thenReturn(List.of());

        Map<String, Object> graph = service.graph(1L, 5, true);

        assertEquals(2, ((List<?>) graph.get("nodes")).size());
        verify(relationshipsService).listActive(1L, 5);
    }

    @Test
    void 空页表返回空图不报错() {
        when(pageMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> graph = service.graph(1L, null, false);

        assertEquals(0, ((List<?>) graph.get("nodes")).size());
        assertEquals(0, ((List<?>) graph.get("edges")).size());
    }
}
