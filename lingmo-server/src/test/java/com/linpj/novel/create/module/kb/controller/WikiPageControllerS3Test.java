package com.linpj.novel.create.module.kb.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.user.entity.AuthorInfo;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.kb.entity.NovelWikiPage;
import com.linpj.novel.create.module.book.mapper.BookChapterMapper;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import com.linpj.novel.create.module.kb.wiki.WikiBootstrapService;
import com.linpj.novel.create.module.kb.wiki.WikiGraphService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.junit.jupiter.api.AfterEach;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S3：Wiki 写接口作者归属校验 + 新建页/别名/图谱/列表端点 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WikiPageControllerS3Test {

    @Mock private WikiPageService wikiPageService;
    @Mock private WikiBootstrapService wikiBootstrapService;
    @Mock private RetrievalRouter retrievalRouter;
    @Mock private WikiGraphService wikiGraphService;
    @Mock private BookInfoService bookInfoService;
    @Mock private AuthorInfoService authorInfoService;
    @Mock private BookChapterMapper bookChapterMapper;

    private WikiPageController controller;

    @BeforeEach
    void setUp() {
        controller = new WikiPageController(wikiPageService, wikiBootstrapService, retrievalRouter,
                wikiGraphService, bookInfoService, authorInfoService, bookChapterMapper);
        BookInfo book = new BookInfo();
        book.setId(1L);
        book.setAuthorId(2L);
        when(bookInfoService.getById(1L)).thenReturn(book);
        AuthorInfo author = new AuthorInfo();
        author.setId(2L);
        author.setUserId(13L);
        when(authorInfoService.getById(2L)).thenReturn(author);
    }

    @AfterEach
    void tearDown() {
        UserStatusContext.clear();
    }

    private void login(long userId) {
        UserStatusContext.set("userId", String.valueOf(userId));
    }

    private NovelWikiPage page() {
        NovelWikiPage page = new NovelWikiPage();
        page.setId(5L);
        page.setBookId(1L);
        page.setEntityType("LOCATION");
        page.setTitle("青云山");
        return page;
    }

    @Test
    void 非作者新建设定页被拒() {
        login(99L);
        Map<String, Object> body = Map.of("entityType", "LOCATION", "title", "青云山");

        assertThrows(BusinessException.class, () -> controller.createPage(1L, body));
    }

    @Test
    void 作者可新建设定页并生成实体键() {
        login(13L);
        when(wikiPageService.createPage(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(page());

        BaseResponse<NovelWikiPage> response = controller.createPage(1L,
                Map.of("entityType", "LOCATION", "title", "青云山", "aliases", List.of("青云")));

        assertEquals(5L, response.getData().getId());
        verify(wikiPageService).createPage(1L, "LOCATION", null, "青云山", null, null, List.of("青云"));
    }

    @Test
    void 角色页不由手动新建接口创建() {
        login(13L);
        assertThrows(BusinessException.class,
                () -> controller.createPage(1L, Map.of("entityType", "CHARACTER", "title", "沈砚")));
    }

    @Test
    void 非作者改别名被拒() {
        login(99L);
        when(wikiPageService.getPage(5L)).thenReturn(page());

        assertThrows(BusinessException.class,
                () -> controller.replaceAliases(5L, Map.of("aliases", List.of("青云"))));
    }

    @Test
    void 别名覆盖回执透传() {
        login(13L);
        when(wikiPageService.getPage(5L)).thenReturn(page());
        when(wikiPageService.replaceAliases(5L, List.of("青云")))
                .thenReturn(Map.of("applied", List.of("青云"), "skipped", List.of()));

        BaseResponse<Map<String, Object>> response = controller.replaceAliases(5L,
                Map.of("aliases", List.of("青云")));

        assertEquals(List.of("青云"), response.getData().get("applied"));
    }

    @Test
    void 定位不存在实体返回404语义() {
        login(13L);
        when(wikiPageService.locateByAlias(1L, "不存在的实体")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.locate(1L, "不存在的实体"));
        assertEquals(com.linpj.novel.create.common.exception.ErrorCode.NOT_FOUND_ERROR.getCode(), ex.getCode());
    }

    @Test
    void 作者可读列表与图谱() {
        login(13L);
        when(wikiPageService.listPages(1L, null, "CANON")).thenReturn(List.of(page()));
        when(wikiGraphService.graph(1L, null, false)).thenReturn(Map.of("nodes", List.of(), "edges", List.of()));

        assertEquals(1, controller.listPages(1L, null, "CANON").getData().size());
        assertEquals(0, ((List<?>) controller.graph(1L, null, false).getData().get("nodes")).size());
    }

    @Test
    void 非作者读图谱被拒() {
        login(99L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.graph(1L, null, false));
        assertEquals(com.linpj.novel.create.common.exception.ErrorCode.FORBIDDEN_ERROR.getCode(), ex.getCode());
    }

    @Test
    void 非作者读未发布书列表被拒() {
        login(99L);
        when(bookChapterMapper.selectCount(any())).thenReturn(0L);

        assertThrows(BusinessException.class, () -> controller.listPages(1L, null, null));
    }

    @Test
    void 非作者读已发布书仅见CANON() {
        login(99L);
        when(bookChapterMapper.selectCount(any())).thenReturn(2L);
        when(wikiPageService.listPages(1L, null, "CANON")).thenReturn(List.of(page()));

        assertEquals(1, controller.listPages(1L, null, "ALL").getData().size());
        verify(wikiPageService).listPages(1L, null, "CANON");
    }

    @Test
    void 非作者读已发布书草稿页详情被拒() {
        login(99L);
        when(bookChapterMapper.selectCount(any())).thenReturn(2L);
        NovelWikiPage draft = page();
        draft.setStatus("DRAFT");
        when(wikiPageService.getPage(5L)).thenReturn(draft);

        assertThrows(BusinessException.class, () -> controller.getPage(5L));
    }
}
