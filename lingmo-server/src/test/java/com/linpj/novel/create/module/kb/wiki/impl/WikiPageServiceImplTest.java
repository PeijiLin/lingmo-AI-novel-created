package com.linpj.novel.create.module.kb.wiki.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiAliasMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiAnchorMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiPageMapper;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAlias;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAnchor;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Wiki 正典页服务单元测试：幂等 upsert / 版本递增 / 别名定位 / 页卡渲染
 *
 * @author HL
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WikiPageServiceImplTest {

    @Mock private NovelWikiPageMapper pageMapper;
    @Mock private NovelWikiAliasMapper aliasMapper;
    @Mock private NovelWikiAnchorMapper anchorMapper;

    private WikiPageServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WikiPageServiceImpl(pageMapper, aliasMapper, anchorMapper);
        // insert 回填 id（模拟 BIGSERIAL）
        lenient().when(pageMapper.insertIfAbsent(any(NovelWikiPage.class))).thenReturn(1L);
        lenient().when(aliasMapper.insert(any(NovelWikiAlias.class))).thenReturn(1);
        lenient().when(aliasMapper.insertIfAbsent(any(NovelWikiAlias.class))).thenReturn(1);
    }

    private NovelWikiPage page(String type, String key, String title) {
        NovelWikiPage page = new NovelWikiPage();
        page.setBookId(1L);
        page.setEntityType(type);
        page.setEntityKey(key);
        page.setTitle(title);
        page.setCanonical("页卡正文");
        page.setAttrs(Map.of("gender", "男"));
        return page;
    }

    @Test
    void createPage生成实体键并写别名() {
        when(pageMapper.selectOne(any())).thenReturn(null);

        NovelWikiPage created = service.createPage(1L, "LOCATION", null, "青云山", "东境第一山",
                Map.of("region", "东境"), List.of("青云", "青云山脉"));

        assertEquals("loc:青云山", created.getEntityKey());
        assertEquals("CANON", created.getStatus());
        assertEquals(1, created.getVersion());
        verify(aliasMapper, org.mockito.Mockito.times(2)).insertIfAbsent(any(NovelWikiAlias.class));
    }

    @Test
    void createPage拒绝空标题与角色类型由控制器负责() {
        org.junit.jupiter.api.Assertions.assertThrows(com.linpj.novel.create.common.exception.BusinessException.class,
                () -> service.createPage(1L, "LOCATION", null, "  ", null, null, List.of()));
    }

    @Test
    void alias全量覆盖并返回冲突回执() {
        NovelWikiPage target = page("LOCATION", "loc:青云山", "青云山");
        target.setId(5L);
        when(pageMapper.selectById(5L)).thenReturn(target);
        NovelWikiAlias occupied = new NovelWikiAlias();
        occupied.setBookId(1L);
        occupied.setPageId(9L);
        when(aliasMapper.selectOne(any())).thenReturn(occupied, null);

        Map<String, Object> result = service.replaceAliases(5L, List.of("冲突名", "新别名"));

        assertEquals(List.of("新别名"), result.get("applied"));
        assertEquals(1, ((List<?>) result.get("skipped")).size());
        verify(aliasMapper).delete(any());
        verify(aliasMapper, org.mockito.Mockito.times(1)).insert(any(NovelWikiAlias.class));
    }

    @Test
    void alias覆盖时同页已有别名不视为冲突() {
        NovelWikiPage target = page("LOCATION", "loc:青云山", "青云山");
        target.setId(5L);
        when(pageMapper.selectById(5L)).thenReturn(target);
        NovelWikiAlias own = new NovelWikiAlias();
        own.setBookId(1L);
        own.setPageId(5L);
        when(aliasMapper.selectOne(any())).thenReturn(own);

        Map<String, Object> result = service.replaceAliases(5L, List.of("青云"));

        assertEquals(List.of("青云"), result.get("applied"));
        assertTrue(((List<?>) result.get("skipped")).isEmpty());
    }

    @Test
    void 锚点按同页同来源同字段去重() {
        NovelWikiAnchor existing = new NovelWikiAnchor();
        existing.setId(7L);
        when(anchorMapper.selectOne(any())).thenReturn(existing);

        NovelWikiAnchor incoming = new NovelWikiAnchor();
        incoming.setPageId(5L);
        incoming.setSourceType("CHAPTER");
        incoming.setSourceId(11L);
        incoming.setField("CANON");
        NovelWikiAnchor result = service.appendAnchorIfAbsent(incoming);

        assertEquals(7L, result.getId());
        verify(anchorMapper, never()).insert(any(NovelWikiAnchor.class));
    }

    @Test
    void 废弃页不参与别名定位() {
        NovelWikiPage deprecated = page("LOCATION", "loc:青云山", "青云山");
        deprecated.setId(5L);
        deprecated.setStatus("DEPRECATED");
        NovelWikiAlias alias = new NovelWikiAlias();
        alias.setPageId(5L);
        when(aliasMapper.selectOne(any())).thenReturn(alias);
        when(pageMapper.selectById(5L)).thenReturn(deprecated);

        assertNull(service.locateByAlias(1L, "青云山"));
    }

    @Test
    void 草稿页可转正但废弃页不可复活() {
        NovelWikiPage draft = page("LOCATION", "loc:青云山", "青云山");
        draft.setId(5L);
        draft.setStatus("DRAFT");
        when(pageMapper.selectById(5L)).thenReturn(draft);

        assertEquals("CANON", service.changeStatus(5L, "CANON").getStatus());
        NovelWikiPage deprecated = page("LOCATION", "loc:青云山", "青云山");
        deprecated.setId(5L);
        deprecated.setStatus("DEPRECATED");
        when(pageMapper.selectById(5L)).thenReturn(deprecated);
        org.junit.jupiter.api.Assertions.assertThrows(com.linpj.novel.create.common.exception.BusinessException.class,
                () -> service.changeStatus(5L, "CANON"));
    }

    // ------------------------------------------------------------------
    // upsert 幂等
    // ------------------------------------------------------------------

    @Test
    void upsertInsertsNewPageWithAliases() {
        when(pageMapper.selectOne(any())).thenReturn(null);

        NovelWikiPage saved = service.upsertPage(page("CHARACTER", "char:1", "林澈"),
                List.of("林澈", " 林澈 ", "小林"));

        assertEquals("CANON", saved.getStatus());
        assertEquals(1, saved.getVersion());
        assertEquals(1L, saved.getId());
        verify(pageMapper).insertIfAbsent(any(NovelWikiPage.class));
        // 归一化后重复的别名只写一次，实际冲突由 uk_wiki_alias 兜底
        verify(aliasMapper, org.mockito.Mockito.times(2)).insertIfAbsent(any(NovelWikiAlias.class));
    }

    @Test
    void upsertReturnsExistingPageWithoutInsert() {
        NovelWikiPage existing = page("CHARACTER", "char:1", "林澈");
        existing.setId(9L);
        existing.setVersion(3);
        when(pageMapper.selectOne(any())).thenReturn(existing);

        NovelWikiPage saved = service.upsertPage(page("CHARACTER", "char:1", "林澈"), null);

        assertEquals(9L, saved.getId());
        assertEquals(3, saved.getVersion());
        verify(pageMapper, never()).insertIfAbsent(any(NovelWikiPage.class));
    }

    @Test
    void upsertFallsBackToWinnerWhenConcurrentInsertConflicts() {
        // 并发 bootstrap：两次先查都为空，一条先插入；另一条 ON CONFLICT DO NOTHING 后回查到已有页，
        // 不得抛唯一键异常把整个初始化事务打挂。
        NovelWikiPage existing = page("CHARACTER", "char:33", "沈岚");
        existing.setId(70L);
        existing.setVersion(1);
        when(pageMapper.selectOne(any())).thenReturn(null, existing);
        when(pageMapper.insertIfAbsent(any(NovelWikiPage.class))).thenReturn(null);

        NovelWikiPage saved = service.upsertPage(page("CHARACTER", "char:33", "沈岚"),
                List.of("沈岚"));

        assertEquals(70L, saved.getId());
        assertEquals(1, saved.getVersion());
        verify(aliasMapper, never()).insertIfAbsent(any(NovelWikiAlias.class));
    }

    @Test
    void upsertThrowsRetryableErrorWhenConflictRowStillUnreadable() {
        when(pageMapper.selectOne(any())).thenReturn(null);
        when(pageMapper.insertIfAbsent(any(NovelWikiPage.class))).thenReturn(null);

        com.linpj.novel.create.common.exception.BusinessException error =
                org.junit.jupiter.api.Assertions.assertThrows(
                        com.linpj.novel.create.common.exception.BusinessException.class,
                        () -> service.upsertPage(page("CHARACTER", "char:33", "沈岚"), List.of("沈岚")));

        assertTrue(error.getMessage().contains("重试"), error.getMessage());
    }

    // ------------------------------------------------------------------
    // 版本递增
    // ------------------------------------------------------------------

    @Test
    void editPageBumpsVersionOnChange() {
        NovelWikiPage existing = page("CHARACTER", "char:1", "林澈");
        existing.setId(5L);
        existing.setVersion(2);
        when(pageMapper.selectById(5L)).thenReturn(existing);

        NovelWikiPage saved = service.editPage(5L, "林澈", "新版正文", null);

        assertEquals(3, saved.getVersion());
        assertEquals("新版正文", saved.getCanonical());
        verify(pageMapper).updateById(existing);
    }

    @Test
    void editPageNoChangeKeepsVersion() {
        NovelWikiPage existing = page("CHARACTER", "char:1", "林澈");
        existing.setId(5L);
        existing.setVersion(2);
        existing.setCanonical("正文");
        when(pageMapper.selectById(5L)).thenReturn(existing);

        service.editPage(5L, "林澈", "正文", null);

        assertEquals(2, existing.getVersion());
        verify(pageMapper, never()).updateById(any(NovelWikiPage.class));
    }

    // ------------------------------------------------------------------
    // 别名定位
    // ------------------------------------------------------------------

    @Test
    void locateMatchesNormalizedAlias() {
        NovelWikiAlias alias = new NovelWikiAlias();
        alias.setBookId(1L);
        alias.setPageId(33L);
        alias.setAlias("林澈");
        alias.setNormalized("林澈");
        when(aliasMapper.selectOne(any())).thenReturn(alias);
        NovelWikiPage target = page("CHARACTER", "char:1", "林澈");
        target.setId(33L);
        when(pageMapper.selectById(33L)).thenReturn(target);

        NovelWikiPage found = service.locateByAlias(1L, " 林澈 ");

        assertNotNull(found);
        assertEquals(33L, found.getId());
    }

    @Test
    void locateReturnsNullWhenMiss() {
        when(aliasMapper.selectOne(any())).thenReturn(null);

        assertNull(service.locateByAlias(1L, "不存在"));
    }

    @Test
    void locateFallsBackToTitleBidirectionalMatch() {
        // QA D9：别名未命中时回退标题——短查询（人名）被带前缀的长标题包含也应命中
        when(aliasMapper.selectOne(any())).thenReturn(null);
        NovelWikiPage target = page("CHARACTER", "char:33", "QA-林澈");
        target.setId(33L);
        target.setStatus("CANON");
        when(pageMapper.selectList(any())).thenReturn(List.of(target));

        NovelWikiPage found = service.locateByAlias(1L, "林澈");

        assertNotNull(found);
        assertEquals(33L, found.getId());
    }

    // ------------------------------------------------------------------
    // 页卡渲染（provenance）
    // ------------------------------------------------------------------

    @Test
    void renderPagesCarriesProvenanceAndAliases() {
        NovelWikiPage p1 = page("CHARACTER", "char:1", "林澈");
        p1.setId(33L);
        p1.setCanonical("三清山弟子。");
        p1.setAttrs(Map.of("gender", "男"));
        when(pageMapper.selectBatchIds(anyList())).thenReturn(List.of(p1));
        NovelWikiAlias alias = new NovelWikiAlias();
        alias.setPageId(33L);
        alias.setAlias("小林");
        alias.setNormalized("小林");
        when(aliasMapper.selectList(any(Wrapper.class))).thenReturn(List.of(alias));

        String rendered = service.renderPages(1L, List.of(33L));

        assertNotNull(rendered);
        assertTrue(rendered.contains("[wiki:33]"), "provenance 标记");
        assertTrue(rendered.contains("小林"), "别名渲染");
        assertTrue(rendered.contains("硬事实"), "attrs 渲染");
        assertTrue(rendered.contains("三清山弟子"), "canonical 渲染");
        assertTrue(rendered.contains("不得自行新增"), "闭世界约束声明");
    }

    @Test
    void renderPagesSkipsDeprecated() {
        NovelWikiPage deprecated = page("CHARACTER", "char:1", "林澈");
        deprecated.setId(33L);
        deprecated.setStatus("DEPRECATED");
        when(pageMapper.selectBatchIds(anyList())).thenReturn(List.of(deprecated));

        String rendered = service.renderPages(1L, List.of(33L));

        assertTrue(rendered != null && !rendered.contains("[wiki:33]"), "废弃页不注入");
    }

    // ------------------------------------------------------------------
    // 归一化
    // ------------------------------------------------------------------

    @Test
    void normalizeStripsSpaceAndFullWidth() {
        assertEquals("林澈", WikiPageServiceImpl.normalize(" 林澈 "));
        assertEquals("abc123", WikiPageServiceImpl.normalize("Ａｂｃ１２３"));
        assertEquals("", WikiPageServiceImpl.normalize("  "));
    }
}
