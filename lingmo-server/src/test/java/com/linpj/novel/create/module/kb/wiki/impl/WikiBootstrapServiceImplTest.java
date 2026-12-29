package com.linpj.novel.create.module.kb.wiki.impl;

import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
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
    @Mock private PlatformTransactionManager txManager;
    @Mock private ObjectProvider<PlatformTransactionManager> txManagerProvider;

    private WikiBootstrapServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WikiBootstrapServiceImpl(
                wikiPageService, characterCardsService, bookInfoService, embeddingIndexService);
        ReflectionTestUtils.setField(service, "embeddingApiKey", "sk-real-key-123");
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
        saved.setEntityType("WORLD_RULE");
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

    @Test
    void 页面已存在且Embedding不可用时仍返回有效页总数() {
        BookInfo book = new BookInfo();
        book.setId(3L);
        book.setBookDesc("旧邮差林守在封港前寄出的信");
        when(bookInfoService.getById(3L)).thenReturn(book);
        when(characterCardsService.getCharacterCardsByProjectId(3L)).thenReturn(List.of());

        // 已存在的世界观页：version>1 且时间不同 → 本次没有新建
        NovelWikiPage existing = new NovelWikiPage();
        existing.setId(9L);
        existing.setEntityType("WORLD_RULE");
        existing.setVersion(2);
        existing.setCreatedAt(new Date(1000L));
        existing.setUpdatedAt(new Date(2000L));
        when(wikiPageService.upsertPage(any(NovelWikiPage.class), anyList())).thenReturn(existing);
        when(wikiPageService.listCanonPages(3L)).thenReturn(List.of(existing));
        // Embedding 服务不可用：0 片段
        when(embeddingIndexService.indexSettingContent(eq(3L), eq(9L), anyString())).thenReturn(0);

        var result = service.bootstrap(3L);

        // 有效页总数为 1（不是本次新建数 0），前端据此提示「页已就绪、检索片段未生成」而非误判为空
        assertEquals(1, result.worldRulePages());
        assertEquals(0, result.characterPages());
        assertEquals(0, result.settingChunks());
    }

    @Test
    void 未配置Embedding时只建页不建块且不抛错() {
        ReflectionTestUtils.setField(service, "embeddingApiKey", "sk-xxxx");
        BookInfo book = new BookInfo();
        book.setId(3L);
        book.setBookDesc("旧邮差林守在封港前寄出的信");
        when(bookInfoService.getById(3L)).thenReturn(book);
        when(characterCardsService.getCharacterCardsByProjectId(3L)).thenReturn(List.of());
        NovelWikiPage saved = new NovelWikiPage();
        saved.setId(9L);
        saved.setEntityType("WORLD_RULE");
        saved.setVersion(1);
        Date now = new Date();
        saved.setCreatedAt(now);
        saved.setUpdatedAt(now);
        when(wikiPageService.upsertPage(any(NovelWikiPage.class), anyList())).thenReturn(saved);
        when(wikiPageService.listCanonPages(3L)).thenReturn(List.of(saved));

        var result = service.bootstrap(3L);

        assertEquals(1, result.worldRulePages());
        assertEquals(0, result.settingChunks());
        verify(embeddingIndexService, never()).indexSettingContent(any(), any(), anyString());
        verify(embeddingIndexService, never()).deleteSettingChunks(any());
    }

    @Test
    void bootstrapMethodIsNotTransactional() throws Exception {
        assertFalse(WikiBootstrapServiceImpl.class.getMethod("bootstrap", Long.class)
                .isAnnotationPresent(Transactional.class));
    }

    @Test
    void embeddingFailureKeepsCommittedPagesAndPropagatesException() {
        when(txManagerProvider.getIfAvailable()).thenReturn(txManager);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
        WikiBootstrapServiceImpl txService = new WikiBootstrapServiceImpl(
                wikiPageService, characterCardsService, bookInfoService, embeddingIndexService, txManagerProvider);
        ReflectionTestUtils.setField(txService, "embeddingApiKey", "sk-real-key-123");

        BookInfo book = new BookInfo();
        book.setId(3L);
        book.setBookDesc("旧邮差林守在封港前寄出的信");
        when(bookInfoService.getById(3L)).thenReturn(book);
        when(characterCardsService.getCharacterCardsByProjectId(3L)).thenReturn(List.of());

        NovelWikiPage saved = new NovelWikiPage();
        saved.setId(9L);
        saved.setEntityType("WORLD_RULE");
        saved.setCanonical(book.getBookDesc());
        saved.setVersion(1);
        Date now = new Date();
        saved.setCreatedAt(now);
        saved.setUpdatedAt(now);
        when(wikiPageService.upsertPage(any(NovelWikiPage.class), anyList())).thenReturn(saved);
        when(wikiPageService.listCanonPages(3L)).thenReturn(List.of(saved));

        IllegalStateException failure = new IllegalStateException("embedding 401");
        when(embeddingIndexService.indexSettingContent(eq(3L), eq(9L), anyString())).thenThrow(failure);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> txService.bootstrap(3L));

        assertSame(failure, thrown);
        InOrder order = inOrder(txManager, wikiPageService, embeddingIndexService);
        order.verify(txManager).getTransaction(any());
        order.verify(wikiPageService).upsertPage(any(NovelWikiPage.class), anyList());
        order.verify(txManager).commit(any());
        order.verify(embeddingIndexService).deleteSettingChunks(3L);
        order.verify(embeddingIndexService).indexSettingContent(eq(3L), eq(9L), anyString());
        verify(txManager, never()).rollback(any());
    }
}
