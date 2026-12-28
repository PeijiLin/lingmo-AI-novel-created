package com.linpj.novel.create.module.book.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.BookCreateRequest;
import com.linpj.novel.create.module.book.pojo.BookInfoUpdateRequest;
import com.linpj.novel.create.module.book.pojo.BookPageRequest;
import com.linpj.novel.create.module.book.pojo.BookPublishRequest;
import com.linpj.novel.create.module.book.pojo.ChapterPageRequest;
import com.linpj.novel.create.module.book.pojo.BookCategoryVo;
import com.linpj.novel.create.module.book.pojo.BookChapterVo;
import com.linpj.novel.create.module.book.pojo.BookContentVo;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.book.service.BookCategoryService;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookContentService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.common.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/** 阅读控制器 */
@RestController
@RequestMapping("/book")
public class ReadingController {

    /** 书籍分类服务 */
    private final BookCategoryService bookCategoryService;

    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;

    /** 书籍内容服务 */
    private final BookContentService bookContentService;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;
    /** 所有权 */
    private final BookOwnershipService ownership;
    /** JWT工具类 */
    private final JwtUtils jwtUtils;

    public ReadingController(BookCategoryService bookCategoryService, BookInfoService bookInfoService,
                             BookContentService bookContentService, BookChapterService bookChapterService,
                             BookOwnershipService ownership, JwtUtils jwtUtils) {
        this.bookCategoryService = bookCategoryService;
        this.bookInfoService = bookInfoService;
        this.bookContentService = bookContentService;
        this.bookChapterService = bookChapterService;
        this.ownership = ownership;
        this.jwtUtils = jwtUtils;
    }

    /** 书目搜索（C1，公开读）：按书名/作者模糊匹配分页 */
    @GetMapping("/search")
    public BaseResponse<Page<BookInfoListVo>> searchBooks(
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "24") Long pageSize,
            @RequestParam(defaultValue = "LATEST") String sort) {
        long num = pageNum == null ? 1L : pageNum;
        long size = pageSize == null ? 24L : pageSize;
        return ResultUtils.success(bookInfoService.searchBooks(keyword, num, size, sort));
    }

    /**
     * 查询小说类型
     * @return
     */
    @GetMapping("/category/list")
    public BaseResponse<Map<String, List<BookCategoryVo>>> queryBookCategories() {
        return ResultUtils.success(bookCategoryService.queryBookCategories());
    }

    /**
     * 根据类型分页查询小说列表
     * @param bookPageRequest
     * @return
     */
    @PostMapping("/page")
    public BaseResponse<Page<BookInfoListVo>> pageBookList(@RequestBody BookPageRequest bookPageRequest) {
        return ResultUtils.success(bookInfoService.pageBookList(bookPageRequest));
    }

    /**
     * 根据章节 id 查询小说内容
     */
    @GetMapping("/content")
    public BaseResponse<BookContentVo> queryBookContentById(Long chapterId) {
        return ResultUtils.success(bookContentService.queryBookContentById(chapterId));
    }

    /**
     * 根据小说id查询小说分页章节信息
     * @param chapterPageRequest
     * @return
     */
    @PostMapping("/chapter/page")
    public BaseResponse<Page<BookChapterVo>> queryBookChapterById(@RequestBody ChapterPageRequest chapterPageRequest) {
        return ResultUtils.success(bookChapterService.queryBookChapterById(chapterPageRequest));
    }

    /**
     * 新建作品（book_info 落库）
     * 作者缺省时自动关联当前登录用户（并在无作者档案时自动创建）。
     * 注：此接口需鉴权（见 WebMvcConfig 拆分），用于创作工作台「新建作品」。
     */
    @PostMapping("/create")
    public BaseResponse<BookInfoListVo> createBook(@RequestBody BookCreateRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        requireValidBookName(request.getBookName());
        return ResultUtils.success(bookInfoService.createBook(request));
    }

    /** 书名入口校验（创建/编辑共用）：非空、≤100 字、不得含标记符号（T5 治理探针式标题落库）。 */
    private void requireValidBookName(String bookName) {
        ThrowsUtils.throwIf(bookName == null || bookName.isBlank(), ErrorCode.PARAMS_ERROR, "书名不能为空");
        ThrowsUtils.throwIf(bookName.length() > 100, ErrorCode.PARAMS_ERROR, "书名不能超过 100 字");
        ThrowsUtils.throwIf(bookName.contains("<") || bookName.contains(">"),
                ErrorCode.PARAMS_ERROR, "书名不能包含 < > 符号");
    }

    /**
     * 编辑作品信息（A2：仅作者可改书名/简介/方向）。
     * 归属校验先行：他人书籍一律 403，不存在返回 40400。
     */
    @PutMapping("/update")
    public BaseResponse<BookInfoListVo> updateBook(@RequestBody BookInfoUpdateRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        // 与 create 同款入口校验：明显非法的输入不必触达归属查询
        requireValidBookName(request.getBookName());
        ownership.requireOwnedBook(request.getBookId());
        return ResultUtils.success(bookInfoService.updateBookInfo(request));
    }

    /**
     * 删除作品（A3：软删除，仅作者）。
     * 已删除的作品从工作台/发现页/榜单/详情整体隐藏；章节与关联数据保留在库。
     */
    @DeleteMapping("/{bookId}")
    public BaseResponse<Void> deleteBook(@PathVariable("bookId") Long bookId) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ownership.requireOwnedBook(bookId);
        bookInfoService.deleteBook(bookId);
        return ResultUtils.success(null, "作品已删除");
    }

    /**
     * 上传/替换封面（B1：multipart 字段 file，jpg/png/webp ≤2MB，仅作者本人）。
     * 归属校验先行：他人书籍 403；格式/大小校验在服务层。
     */
    @PostMapping("/{bookId}/cover")
    public BaseResponse<String> uploadCover(@PathVariable("bookId") Long bookId,
                                            @RequestParam("file") MultipartFile file) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bookInfoService.uploadBookCover(bookId, file), "封面已更新");
    }

    /**
     * 全书导出（B4，仅作者本人）：format=txt/md，source=published/draft，流式输出附件下载。
     * 归属校验先行，他人书籍 403；文件名含书名与版本标注。
     */
    @GetMapping("/{bookId}/export")
    public void exportBook(@PathVariable("bookId") Long bookId,
                           @RequestParam(defaultValue = "txt") String format,
                           @RequestParam(defaultValue = "published") String source,
                           jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的作品ID");
        String fmt = format == null ? "txt" : format.trim().toLowerCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!"txt".equals(fmt) && !"md".equals(fmt), ErrorCode.PARAMS_ERROR, "导出格式仅支持 txt 或 md");
        String src = source == null ? "published" : source.trim().toLowerCase(java.util.Locale.ROOT);
        ThrowsUtils.throwIf(!"published".equals(src) && !"draft".equals(src),
                ErrorCode.PARAMS_ERROR, "导出来源仅支持 published 或 draft");
        BookInfo book = ownership.requireOwnedBook(bookId);
        String filename = (book.getBookName() == null ? "novel" : book.getBookName())
                + ("draft".equals(src) ? "-草稿版" : "-发布版") + "." + fmt;
        String encoded = java.net.URLEncoder.encode(filename, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
        response.setContentType("md".equals(fmt) ? "text/markdown;charset=UTF-8" : "text/plain;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        bookInfoService.exportBook(bookId, fmt, src, response.getOutputStream());
    }

    /**
     * 发布作品：章节草稿（create_book）转展示侧章节，并回写作品统计。
     */
    @PutMapping("/publish")
    public BaseResponse<Void> publishBook(@RequestBody BookPublishRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        ownership.requireOwnedBook(request.bookId());
        bookInfoService.publishBook(request);
        return ResultUtils.success(null, "发布成功");
    }

    /**
     * 阅读量 +1（阅读器打开章节时上报）
     */
    @PostMapping("/read/increment")
    public BaseResponse<Void> incrementReading(@RequestBody Map<String, Object> payload,
                                               HttpServletRequest request) {
        // 本端点是公开读接口（拦截器不解析令牌）：能拿到 Bearer 就解析出用户做去重，拿不到按匿名计数
        Long userId = null;
        String authHeader = request == null ? null : request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            try {
                userId = Long.valueOf(jwtUtils.getUserIdFromToken(authHeader.substring(7).trim()));
            } catch (Exception ignored) {
                // 令牌无效时按匿名处理，不阻断正常阅读计数
            }
        }
        bookInfoService.incrementReadingCount(toLong(payload == null ? null : payload.get("bookId")), userId,
                request == null ? null : request.getRemoteAddr());
        return ResultUtils.success();
    }

    /**
     * 轻量榜单：按阅读量倒序
     */
    @GetMapping("/ranking")
    public BaseResponse<List<BookInfoListVo>> queryRanking(
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "period", required = false) String period,
            @RequestParam(value = "categoryId", required = false) Long categoryId) {
        int n = limit == null ? 20 : limit;
        return ResultUtils.success(bookInfoService.queryRanking(n, period, categoryId));
    }

    /** 转换为长整数 */
    private Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        return Long.valueOf(String.valueOf(value));
    }
}
