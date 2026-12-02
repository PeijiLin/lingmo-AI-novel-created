package com.linpj.novel.create.service.wiki.impl;

import com.linpj.novel.create.pojo.entity.BookInfo;
import com.linpj.novel.create.pojo.entity.NovelWikiPage;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.CharacterCardsService;
import com.linpj.novel.create.service.ingest.EmbeddingIndexService;
import com.linpj.novel.create.service.wiki.WikiPageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Wiki 初始化：作品简介作为世界观缺省来源 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WikiBootstrapServiceImplTest {

    @Mock private WikiPageService wikiPageService;
    @Mock private CharacterCardsService characterCardsService;
    @Mock private BookInfoService bookInfoService;
    @Mock private EmbeddingIndexService embeddingIndexService;

    private WikiBootstrapServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WikiBootstrapServiceImpl(
                wikiPageService, characterCardsService, bookInfoService, embeddingIndexService);
    }

    @Test
    void 作品简介在没有世界观字段时仍生成世界观正典页() {
        BookInfo book = new BookInfo();
        book.setId(3L);
        book.setBookDesc("旧邮差林守在封港前寄出的信");
        book.setWorldSetting(null);
        when(bookInfoService.getById(3L)).thenReturn(book);
        when(characterCardsService.getCharacterCardsByProjectId(3L)).thenReturn(List.of());

        NovelWikiPage saved = new NovelWikiPage();
        saved.setId(9L);
        saved.setVersion(1);
        Date now = new Date();
        saved.setCreatedAt(now);
        saved.setUpdatedAt(now);
        when(wikiPageService.upsertPage(any(NovelWikiPage.class), anyList())).thenReturn(saved);
        when(wikiPageService.listCanonPages(3L)).thenReturn(List.of(saved));
        when(embeddingIndexService.indexSettingContent(eq(3L), eq(9L), anyString())).thenReturn(1);

        var result = service.bootstrap(3L);

        assertEquals(1, result.worldRulePages());
        ArgumentCaptor<NovelWikiPage> captor = ArgumentCaptor.forClass(NovelWikiPage.class);
        verify(wikiPageService).upsertPage(captor.capture(), anyList());
        assertEquals(book.getBookDesc(), captor.getValue().getCanonical());
    }
}
