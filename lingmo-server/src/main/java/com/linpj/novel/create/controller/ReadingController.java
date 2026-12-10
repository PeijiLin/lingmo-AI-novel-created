package com.linpj.novel.create.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.BookCreateRequest;
import com.linpj.novel.create.pojo.dto.BookInfoUpdateRequest;
import com.linpj.novel.create.pojo.dto.BookPageRequest;
import com.linpj.novel.create.pojo.dto.BookPublishRequest;
import com.linpj.novel.create.pojo.dto.ChapterPageRequest;
import com.linpj.novel.create.pojo.vo.BookCategoryVo;
import com.linpj.novel.create.pojo.vo.BookChapterVo;
import com.linpj.novel.create.pojo.vo.BookContentVo;
import com.linpj.novel.create.pojo.vo.BookInfoListVo;
import com.linpj.novel.create.service.BookCategoryService;
import com.linpj.novel.create.service.BookChapterService;
import com.linpj.novel.create.service.BookContentService;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/book")
public class ReadingController {

    private final BookCategoryService bookCategoryService;

    private final BookInfoService bookInfoService;

    private final BookContentService bookContentService;
    private final BookChapterService bookChapterService;
    private final BookOwnershipService ownership;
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
        String bookName = request.getBookName();
        ThrowsUtils.throwIf(bookName == null || bookName.isBlank(), ErrorCode.PARAMS_ERROR, "书名不能为空");
        ThrowsUtils.throwIf(bookName.length() > 100, ErrorCode.PARAMS_ERROR, "书名不能超过 100 字");
        return ResultUtils.success(bookInfoService.createBook(request));
    }

    /**
     * 编辑作品信息（A2：仅作者可改书名/简介/方向）。
     * 归属校验先行：他人书籍一律 403，不存在返回 40400。
     */
    @PutMapping("/update")
    public BaseResponse<BookInfoListVo> updateBook(@RequestBody BookInfoUpdateRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        // 与 create 同款入口校验：明显非法的输入不必触达归属查询
        String bookName = request.getBookName();
        ThrowsUtils.throwIf(bookName == null || bookName.isBlank(), ErrorCode.PARAMS_ERROR, "书名不能为空");
        ThrowsUtils.throwIf(bookName.length() > 100, ErrorCode.PARAMS_ERROR, "书名不能超过 100 字");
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
        bookInfoService.incrementReadingCount(toLong(payload == null ? null : payload.get("bookId")), userId);
        return ResultUtils.success();
    }

    /**
     * 轻量榜单：按阅读量倒序
     */
    @GetMapping("/ranking")
    public BaseResponse<List<BookInfoListVo>> queryRanking(@RequestParam(value = "limit", required = false) Integer limit) {
        int n = limit == null ? 20 : limit;
        return ResultUtils.success(bookInfoService.queryRanking(n));
    }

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
