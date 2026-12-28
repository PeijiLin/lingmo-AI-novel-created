package com.linpj.novel.create.module.kb.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.user.pojo.AuthorInfo;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAnchor;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.book.mapper.BookChapterMapper;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.user.service.AuthorInfoService;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import com.linpj.novel.create.module.kb.wiki.WikiBootstrapService;
import com.linpj.novel.create.module.kb.wiki.WikiGraphService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Wiki 正典页接口（M3：页卡查询/编辑/状态 + S3 建页/别名/依据/图谱）
 *
 * <p>路径风格对齐 knowledgeBase：context-path /api + /wiki/*。
 * 前端浏览器路径为 /api/wiki/*。
 *
 * @author HL
 */
@RestController
@RequestMapping("/wiki")
public class WikiPageController {

    /** Wiki页面服务 */
    private final WikiPageService wikiPageService;
    /** Wiki启动初始化服务 */
    private final WikiBootstrapService wikiBootstrapService;
    /** 检索Router类 */
    private final RetrievalRouter retrievalRouter;
    /** WikiGraph服务 */
    private final WikiGraphService wikiGraphService;
    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 作者信息服务 */
    private final AuthorInfoService authorInfoService;
    /** 书籍章节映射器 */
    private final BookChapterMapper bookChapterMapper;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;

    /** 兼容既有单测的构造（无可读章节服务时回退到章节行数判定）。 */
    public WikiPageController(WikiPageService wikiPageService,
                              WikiBootstrapService wikiBootstrapService,
                              RetrievalRouter retrievalRouter,
                              WikiGraphService wikiGraphService,
                              BookInfoService bookInfoService,
                              AuthorInfoService authorInfoService,
                              BookChapterMapper bookChapterMapper) {
        this(wikiPageService, wikiBootstrapService, retrievalRouter, wikiGraphService,
                bookInfoService, authorInfoService, bookChapterMapper, null);
    }

    @Autowired
    public WikiPageController(WikiPageService wikiPageService,
                              WikiBootstrapService wikiBootstrapService,
                              RetrievalRouter retrievalRouter,
                              WikiGraphService wikiGraphService,
                              BookInfoService bookInfoService,
                              AuthorInfoService authorInfoService,
                              BookChapterMapper bookChapterMapper,
                              BookChapterService bookChapterService) {
        this.wikiPageService = wikiPageService;
        this.wikiBootstrapService = wikiBootstrapService;
        this.retrievalRouter = retrievalRouter;
        this.wikiGraphService = wikiGraphService;
        this.bookInfoService = bookInfoService;
        this.authorInfoService = authorInfoService;
        this.bookChapterMapper = bookChapterMapper;
        this.bookChapterService = bookChapterService;
    }

    /** 写接口统一归属校验：book.authorId → author.userId == 当前登录用户 */
    private void requireAuthor(Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        Long userId = UserStatusContext.getCurrentUserId();
        ThrowsUtils.throwIf(userId == null, ErrorCode.NOT_LOGIN_ERROR, "请先登录");
        BookInfo book = bookInfoService.getById(bookId);
        ThrowsUtils.throwIf(book == null, ErrorCode.NOT_FOUND_ERROR, "书籍不存在");
        AuthorInfo author = book.getAuthorId() == null ? null : authorInfoService.getById(book.getAuthorId());
        ThrowsUtils.throwIf(author == null || !userId.equals(author.getUserId()),
                ErrorCode.FORBIDDEN_ERROR, "仅作品作者可维护正典设定");
    }

    /** 当前登录用户是否为本书作者（读接口分层用；不满足不抛错，交由各端点决定语义） */
    private boolean isAuthorOf(Long bookId) {
        Long userId = UserStatusContext.getCurrentUserId();
        if (userId == null || bookId == null) {
            return false;
        }
        BookInfo book = bookInfoService.getById(bookId);
        if (book == null || book.getAuthorId() == null) {
            return false;
        }
        AuthorInfo author = authorInfoService.getById(book.getAuthorId());
        return author != null && userId.equals(author.getUserId());
    }

    /** 本书是否已有可读章节（DEF-14：与详情页同一口径，草稿章不算「已发布」） */
    private boolean hasPublishedChapters(Long bookId) {
        if (bookChapterService != null) {
            return !bookChapterService.listReadable(bookId).isEmpty();
        }
        Long count = bookChapterMapper.selectCount(new LambdaQueryWrapper<BookChapter>()
                .eq(BookChapter::getBookId, bookId));
        return count != null && count > 0;
    }

    /** 非作者可读门禁：本书须已有发布章节；且各端点须再强制只见 CANON 页（阅读器注解场景） */
    private void requireReadableBook(Long bookId) {
        ThrowsUtils.throwIf(!isAuthorOf(bookId) && !hasPublishedChapters(bookId),
                ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容");
    }

    /**
     * M4 检索路由调试端点：三段式检索本书证据（实体定位→锚点下钻→相似度兜底）。
     */
    @GetMapping("/{bookId}/retrieve")
    public BaseResponse<List<RetrievalRouter.Evidence>> retrieve(
            @PathVariable Long bookId,
            @RequestParam String q,
            @RequestParam(required = false) Integer topK) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        ThrowsUtils.throwIf(q == null || q.isBlank(), ErrorCode.PARAMS_ERROR, "查询不能为空");
        requireAuthor(bookId);
        return ResultUtils.success(retrievalRouter.retrieve(bookId, q, topK));
    }

    /** 本书页清单（entityType / status 过滤；status 缺省 CANON，ALL 含废弃） */
    @GetMapping("/{bookId}/pages")
    public BaseResponse<List<NovelWikiPage>> listPages(
            @PathVariable Long bookId,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String status) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        if (!isAuthorOf(bookId)) {
            // 读者通道（阅读器实体注解）：仅已发布书籍可读，且强制只见 CANON 页
            requireReadableBook(bookId);
            status = "CANON";
        }
        return ResultUtils.success(wikiPageService.listPages(bookId, entityType, status));
    }

    /** 单页详情（含别名） */
    @GetMapping("/page/{pageId}")
    public BaseResponse<Map<String, Object>> getPage(@PathVariable Long pageId) {
        NovelWikiPage page = wikiPageService.getPage(pageId);
        if (!isAuthorOf(page.getBookId())) {
            requireReadableBook(page.getBookId());
            ThrowsUtils.throwIf(!"CANON".equals(page.getStatus()),
                    ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容");
        }
        return ResultUtils.success(Map.of(
                "page", page,
                "aliases", wikiPageService.aliasesOf(pageId)));
    }

    /** 别名定位（实体定位入口：正文/查询里的名字 → 正典页） */
    @GetMapping("/{bookId}/locate")
    public BaseResponse<NovelWikiPage> locate(
            @PathVariable Long bookId,
            @RequestParam String name) {
        requireAuthor(bookId);
        ThrowsUtils.throwIf(name == null || name.isBlank(), ErrorCode.PARAMS_ERROR, "名称不能为空");
        NovelWikiPage page = wikiPageService.locateByAlias(bookId, name);
        ThrowsUtils.throwIf(page == null, ErrorCode.NOT_FOUND_ERROR, "未找到匹配的正典页");
        return ResultUtils.success(page);
    }

    /** 依据锚点（按 id 升序） */
    @GetMapping("/page/{pageId}/anchors")
    public BaseResponse<List<NovelWikiAnchor>> anchors(@PathVariable Long pageId) {
        NovelWikiPage page = wikiPageService.getPage(pageId);
        requireAuthor(page.getBookId());
        return ResultUtils.success(wikiPageService.anchorsOf(pageId));
    }

    /** 图谱：默认 CANON 页 + 当前章号；includeDraft=true 时含 DRAFT */
    @GetMapping("/{bookId}/graph")
    public BaseResponse<Map<String, Object>> graph(
            @PathVariable Long bookId,
            @RequestParam(required = false) Integer chapter,
            @RequestParam(defaultValue = "false") boolean includeDraft) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        requireAuthor(bookId);
        return ResultUtils.success(wikiGraphService.graph(bookId, chapter, includeDraft));
    }

    /** 新建非角色设定页（角色页请通过角色卡/同步维护） */
    @PostMapping("/{bookId}/page")
    public BaseResponse<NovelWikiPage> createPage(@PathVariable Long bookId,
                                                  @RequestBody Map<String, Object> body) {
        requireAuthor(bookId);
        ThrowsUtils.throwIf(body == null, ErrorCode.PARAMS_ERROR);
        String entityType = str(body.get("entityType"));
        ThrowsUtils.throwIf("CHARACTER".equalsIgnoreCase(entityType),
                ErrorCode.PARAMS_ERROR, "角色设定页请通过角色卡维护");
        NovelWikiPage page = wikiPageService.createPage(bookId, entityType, str(body.get("entityKey")),
                str(body.get("title")), str(body.get("canonical")), body.get("attrs"),
                stringList(body.get("aliases")));
        return ResultUtils.success(page);
    }

    /** 别名全量覆盖（冲突项随 skipped 回执，不静默丢失） */
    @PutMapping("/page/{pageId}/aliases")
    public BaseResponse<Map<String, Object>> replaceAliases(@PathVariable Long pageId,
                                                           @RequestBody Map<String, Object> body) {
        NovelWikiPage page = wikiPageService.getPage(pageId);
        requireAuthor(page.getBookId());
        return ResultUtils.success(wikiPageService.replaceAliases(pageId,
                body == null ? List.of() : stringList(body.get("aliases"))));
    }

    /** 编辑页卡（版本 +1；未变更字段传 null） */
    @PutMapping("/page/{pageId}")
    public BaseResponse<NovelWikiPage> editPage(
            @PathVariable Long pageId,
            @RequestBody Map<String, Object> body) {
        NovelWikiPage page = wikiPageService.getPage(pageId);
        requireAuthor(page.getBookId());
        ThrowsUtils.throwIf(body == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(wikiPageService.editPage(
                pageId,
                str(body.get("title")),
                str(body.get("canonical")),
                body.get("attrs")));
    }

    /** 状态流转（DRAFT→CANON / CANON→DEPRECATED） */
    @PutMapping("/page/{pageId}/status")
    public BaseResponse<NovelWikiPage> changeStatus(
            @PathVariable Long pageId,
            @RequestBody Map<String, String> body) {
        NovelWikiPage page = wikiPageService.getPage(pageId);
        requireAuthor(page.getBookId());
        String target = body == null ? null : body.get("status");
        return ResultUtils.success(wikiPageService.changeStatus(pageId, target));
    }

    /** 删除页（危险操作：级联别名/锚点/图谱边） */
    @DeleteMapping("/page/{pageId}")
    public BaseResponse<Void> deletePage(@PathVariable Long pageId) {
        NovelWikiPage page = wikiPageService.getPage(pageId);
        requireAuthor(page.getBookId());
        wikiPageService.deletePage(pageId);
        return ResultUtils.success(null);
    }

    /** 从角色卡/世界观初始化正典页（幂等，可重复执行；作者可再编辑校对） */
    @PostMapping("/{bookId}/bootstrap")
    public BaseResponse<WikiBootstrapService.BootstrapResult> bootstrap(@PathVariable Long bookId) {
        requireAuthor(bookId);
        return ResultUtils.success(wikiBootstrapService.bootstrap(bookId));
    }

    /** str */
    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 字符串列出 */
    private static List<String> stringList(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
        }
        return value == null ? List.of() : List.of(String.valueOf(value));
    }
}
