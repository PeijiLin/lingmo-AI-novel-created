package com.linpj.novel.create.module.worldstate.service;

import com.linpj.novel.create.module.creation.agent.WikiCuratorAgent;
import com.linpj.novel.create.module.kb.mapper.NovelWikiEdgeMapper;
import com.linpj.novel.create.module.kb.entity.NovelWikiEdge;
import com.linpj.novel.create.module.kb.entity.NovelWikiPage;
import com.linpj.novel.create.module.creation.pipeline.model.WikiDelta;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S4：引文校验 / canonical 截断 / 图谱边幂等 / 单页故障隔离 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WikiCuratorServiceTest {

    private static final String CONTENT = "沈砚在青云山铸钟。阿宁站在旁边。沈砚是阿宁的师父。";

    @Mock private WikiCuratorAgent curatorAgent;
    @Mock private WikiPageService wikiPageService;
    @Mock private NovelWikiEdgeMapper edgeMapper;
    @Mock private EmbeddingIndexService embeddingIndexService;

    private WikiCuratorService service;

    @BeforeEach
    void setUp() {
        service = new WikiCuratorService(curatorAgent, wikiPageService, edgeMapper, embeddingIndexService);
    }

    private WikiDelta.Fact fact(String type, String name, String append, String quote) {
        WikiDelta.Fact f = new WikiDelta.Fact();
        f.setEntityType(type);
        f.setName(name);
        f.setCanonicalAppend(append);
        f.setQuote(quote);
        return f;
    }

    private WikiDelta.Relation relation(String from, String to, String type) {
        WikiDelta.Relation r = new WikiDelta.Relation();
        r.setFrom(from);
        r.setTo(to);
        r.setRelationType(type);
        r.setDescription("本章确认");
        return r;
    }

    private WikiDelta delta(List<WikiDelta.Fact> facts, List<WikiDelta.Relation> relations) {
        WikiDelta d = new WikiDelta();
        d.setFacts(facts);
        d.setRelations(relations);
        return d;
    }

    private NovelWikiPage page(long id, String canonical) {
        NovelWikiPage p = new NovelWikiPage();
        p.setId(id);
        p.setBookId(1L);
        p.setStatus("CANON");
        p.setCanonical(canonical);
        p.setUpdatedAt(new Date(1000L));
        return p;
    }

    private void stubDelta(WikiDelta delta) {
        when(curatorAgent.curate(anyLong(), any(), anyInt(), any()))
                .thenReturn(new WikiCuratorAgent.CurateResult(delta, 10L));
    }

    @Test
    void 引文不在正文中被丢弃() {
        stubDelta(delta(List.of(fact("LOCATION", "青云山", "炉火重燃", "正文里根本没有这句话")), List.of()));

        int updated = service.curate(1L, 41L, 3, "雪夜", CONTENT);

        assertEquals(0, updated);
        verify(wikiPageService, never()).createPage(any(), any(), any(), any(), any(), any(), any());
        verify(wikiPageService, never()).editPage(any(), any(), any(), any());
    }

    @Test
    void 重复定稿不重复追加正文段() {
        NovelWikiPage existing = page(5L, "基础设定\n第3章：炉火重燃。");
        when(wikiPageService.locateByAlias(1L, "青云山")).thenReturn(existing);
        when(wikiPageService.getPage(5L)).thenReturn(existing);
        stubDelta(delta(List.of(fact("LOCATION", "青云山", "炉火重燃。", "沈砚在青云山铸钟")), List.of()));

        service.curate(1L, 41L, 3, "雪夜", CONTENT);
        service.curate(1L, 41L, 3, "雪夜", CONTENT);

        verify(wikiPageService, never()).editPage(any(), any(), any(), any());
    }

    @Test
    void 新事实追加并写依据锚点() {
        NovelWikiPage existing = page(5L, "基础设定");
        when(wikiPageService.locateByAlias(1L, "青云山")).thenReturn(existing);
        when(wikiPageService.getPage(5L)).thenReturn(existing);
        stubDelta(delta(List.of(fact("LOCATION", "青云山", "炉火重燃。", "沈砚在青云山铸钟")), List.of()));

        int updated = service.curate(1L, 41L, 3, "雪夜", CONTENT);

        assertEquals(1, updated);
        verify(wikiPageService).editPage(eq(5L), eq(null),
                eq("基础设定\n第3章：炉火重燃。"), eq(null));
        verify(wikiPageService).appendAnchorIfAbsent(any());
    }

    @Test
    void 图谱边按唯一键更新而不是重复插入() {
        NovelWikiPage from = page(5L, "基础");
        NovelWikiPage to = page(6L, "基础");
        when(wikiPageService.locateByAlias(1L, "沈砚")).thenReturn(from);
        when(wikiPageService.locateByAlias(1L, "阿宁")).thenReturn(to);
        when(wikiPageService.getPage(5L)).thenReturn(from);
        when(wikiPageService.getPage(6L)).thenReturn(to);
        NovelWikiEdge existing = new NovelWikiEdge();
        existing.setId(9L);
        when(edgeMapper.selectOne(any())).thenReturn(existing);
        stubDelta(delta(List.of(
                fact("CHARACTER", "沈砚", "开炉。", "沈砚在青云山铸钟"),
                fact("CHARACTER", "阿宁", "旁观。", "阿宁站在旁边")),
                List.of(relation("沈砚", "阿宁", "MENTOR"))));

        service.curate(1L, 41L, 3, "雪夜", CONTENT);

        verify(edgeMapper, never()).insert(any(NovelWikiEdge.class));
        verify(edgeMapper).updateById(existing);
    }

    @Test
    void 单条事实失败不影响其他页() {
        NovelWikiPage good = page(5L, "基础");
        when(wikiPageService.locateByAlias(1L, "青云山"))
                .thenReturn(good)
                .thenThrow(new RuntimeException("数据库抖动"));
        when(wikiPageService.getPage(5L)).thenReturn(good);
        stubDelta(delta(List.of(
                fact("LOCATION", "青云山", "炉火重燃。", "沈砚在青云山铸钟"),
                fact("LOCATION", "青云山", "雪夜。", "阿宁站在旁边")), List.of()));

        int updated = service.curate(1L, 41L, 3, "雪夜", CONTENT);

        assertEquals(1, updated);
        verify(wikiPageService, times(1)).editPage(any(), any(), any(), any());
    }

    @Test
    void 策展整体失败向上抛而不是静默返回零() {
        when(curatorAgent.curate(anyLong(), any(), anyInt(), any()))
                .thenThrow(new RuntimeException("策展模型通道异常"));

        assertThrows(IllegalStateException.class, () -> service.curate(1L, 41L, 3, "雪夜", CONTENT));
    }

    @Test
    void SETTING重建失败向上抛且页卡已落库() {
        NovelWikiPage existing = page(5L, "基础设定");
        when(wikiPageService.locateByAlias(1L, "青云山")).thenReturn(existing);
        when(wikiPageService.getPage(5L)).thenReturn(existing);
        stubDelta(delta(List.of(fact("LOCATION", "青云山", "炉火重燃。", "沈砚在青云山铸钟")), List.of()));
        org.mockito.Mockito.doThrow(new RuntimeException("embedding 通道超时"))
                .when(embeddingIndexService).indexSettingContent(anyLong(), anyLong(), any());

        assertThrows(IllegalStateException.class, () -> service.curate(1L, 41L, 3, "雪夜", CONTENT));

        // 页卡追加已落库，重索引失败只影响向量片段，重试时可自愈
        verify(wikiPageService).editPage(eq(5L), eq(null),
                eq("基础设定\n第3章：炉火重燃。"), eq(null));
    }

    @Test
    void canonical超出上限时保留基础与最近五章() {
        StringBuilder sb = new StringBuilder("基础设定");
        for (int i = 1; i <= 10; i++) {
            sb.append("\n第").append(i).append("章：").append("事".repeat(300));
        }
        String result = WikiCuratorService.appendFact(sb.toString(), 11, "新章事实");

        assertTrue(result.length() <= WikiCuratorService.CANON_LIMIT);
        assertTrue(result.contains("第11章：新章事实"));
        assertTrue(result.contains("第10章："));
        assertFalse(result.contains("第1章："));
        assertTrue(result.contains("更早章节事实已压缩"));
    }
}
