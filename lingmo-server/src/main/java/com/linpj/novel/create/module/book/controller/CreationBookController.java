package com.linpj.novel.create.module.book.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.pojo.ChapterReorderRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookAddRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookPageRequest;
import com.linpj.novel.create.module.book.pojo.CreateBookUpdateRequest;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.book.pojo.BookInfoListVo;
import com.linpj.novel.create.module.book.pojo.CreateBookVo;
import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.book.service.WorkbenchSummaryService;
import com.linpj.novel.create.common.utils.CommonHandle;
import com.linpj.novel.create.common.utils.JwtUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * @author HL
 */
@RestController
@RequestMapping("/creation")
public class CreationBookController {

    /** 创建书籍服务 */
    private final CreateBookService createBookService;
    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 所有权 */
    private final BookOwnershipService ownership;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;

    public CreationBookController(CreateBookService createBookService, BookInfoService bookInfoService,
                                  BookOwnershipService ownership, BookChapterService bookChapterService) {
        this.createBookService = createBookService;
        this.bookInfoService = bookInfoService;
        this.ownership = ownership;
        this.bookChapterService = bookChapterService;
    }

    /** T20：白名单路径的可选登录解析（setter 注入，存量单测构造不受影响） */
    private JwtUtils jwtUtils;

    /** 工作台批量摘要服务（setter 注入，存量单测构造不受影响） */
    private WorkbenchSummaryService workbenchSummaryService;

    @Autowired
    public void setJwtUtils(JwtUtils jwtUtils) {
        this.jwtUtils = jwtUtils;
    }

    @Autowired(required = false)
    public void setWorkbenchSummaryService(WorkbenchSummaryService workbenchSummaryService) {
        this.workbenchSummaryService = workbenchSummaryService;
    }

    /** 解析可选用户ID */
    private Long resolveOptionalUserId(HttpServletRequest request) {
        String header = request == null ? null : request.getHeader("Authorization");
        if (jwtUtils != null) {
            Long userId = jwtUtils.getOptionalUserId(header);
            if (userId != null) return userId;
        }
        return UserStatusContext.getCurrentUserId();
    }

    /**
     * 添加可编辑的章节信息
     * @param createBookAddRequest
     * @return
     */
    @PostMapping("/add")
    public BaseResponse<CreateBookVo> addCreateBook(@RequestBody CreateBookAddRequest createBookAddRequest) {
        ThrowsUtils.throwIf(CommonHandle.isNull(createBookAddRequest), ErrorCode.PARAMS_ERROR);
        Long authorId = ownership.requireOwnedBook(createBookAddRequest.getBookId()).getAuthorId();
        createBookAddRequest.setAuthorId(authorId);
        return ResultUtils.success(createBookService.addCreateBook(createBookAddRequest));
    }

    /**
     * 更新章节
     * @param request
     * @return
     */
    @PutMapping("/update")
    public BaseResponse<Long> updateCreateBook(@RequestBody CreateBookUpdateRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        CreateBook persisted = ownership.requireOwnedChapter(request.id());
        Long revision = persisted.getContentRevision();
        // 带正文的更新必须携带版本（乐观锁不可绕过）；仅改标题/简介的元数据更新可不带
        ThrowsUtils.throwIf(request.content() != null && request.expectedContentRevision() == null,
                ErrorCode.PARAMS_ERROR, "缺少章节版本，请刷新后重试");
        ThrowsUtils.throwIf(request.expectedContentRevision() != null
                        && !request.expectedContentRevision().equals(revision),
                ErrorCode.CONFLICT_ERROR, "章节已被更新，请保留当前编辑内容并重新打开章节");
        CreateBook update = new CreateBook();
        update.setId(persisted.getId());
        update.setBookId(persisted.getBookId());
        update.setContentRevision(revision);
        update.setTitle(request.title());
        update.setSynopsis(request.synopsis());
        update.setWordCount(request.wordCount());
        update.setContent(request.content());
        createBookService.updateCreateBook(update);
        return ResultUtils.success(update.getContentRevision(), "更新成功");
    }

    /**
     * 删除章节草稿（A4：仅作者本人、仅未发布草稿；删后其余章号保持原样，不自动补位）。
     * 归属校验先行：他人章节 403，不存在 40400。
     */
    @DeleteMapping("/chapter/{id}")
    public BaseResponse<Void> deleteChapter(@PathVariable("id") Long id) {
        CreateBook persisted = ownership.requireOwnedChapter(id);
        createBookService.deleteChapter(persisted);
        return ResultUtils.success(null, "章节已删除");
    }

    /**
     * 章节重排（A4：提交全书章节 id 的期望顺序；已发布章节章号固定，拒绝不完整/重复列表）。
     */
    @PutMapping("/chapter/reorder")
    public BaseResponse<List<CreateBookVo>> reorderChapters(@RequestBody ChapterReorderRequest request) {
        ThrowsUtils.throwIf(request == null || request.bookId() == null || request.bookId() <= 0
                || request.chapterIds() == null || request.chapterIds().isEmpty(),
                ErrorCode.PARAMS_ERROR, "请选择要调整顺序的章节");
        ownership.requireOwnedBook(request.bookId());
        return ResultUtils.success(createBookService.reorderChapters(request.bookId(), request.chapterIds()));
    }

    /** 查询当前登录作者的工作台作品批量摘要（禁止客户端自报 userId）。 */
    @GetMapping("/workbench/summary")
    public BaseResponse<WorkbenchSummaryVo> workbenchSummary() {
        Long userId = ownership.requireCurrentUser();
        ThrowsUtils.throwIf(workbenchSummaryService == null, ErrorCode.SYSTEM_ERROR, "工作台摘要服务不可用");
        return ResultUtils.success(workbenchSummaryService.summarizeForUser(userId));
    }

    /** 按作者ID查询创建书籍列出 */
    @GetMapping("/book/author")
    public BaseResponse<List<BookInfoListVo>> queryCreateBookListByAuthorId(Long userId) {
        ThrowsUtils.throwIf(CommonHandle.isNull(userId), ErrorCode.PARAMS_ERROR);
        ThrowsUtils.throwIf(!ownership.requireCurrentUser().equals(userId), ErrorCode.FORBIDDEN_ERROR);
        return ResultUtils.success(bookInfoService.queryBookListByAuthorId(userId));
    }

    /**
     * 根据图书id查找编辑的书
     * @param createBookPageRequest
     * @return
     */
    @PostMapping("/page/id")
    public BaseResponse<Page<CreateBookVo>> createBookPageByBookId(@RequestBody CreateBookPageRequest createBookPageRequest) {
        ThrowsUtils.throwIf(CommonHandle.isNull(createBookPageRequest), ErrorCode.PARAMS_ERROR);
        ownership.requireOwnedBook(createBookPageRequest.getBookId());
        return ResultUtils.success(createBookService.createBookPageByBookId(createBookPageRequest));
    }


    /**
     * 通过bookId查询
     * @param bookId
     * @return
     */
    @GetMapping("/bookInfo/id")
    public BaseResponse<BookInfoListVo> queryBookInfoById(Long bookId, HttpServletRequest request) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "无效的书籍ID");
        BookInfoListVo vo = bookInfoService.queryBookInfoById(bookId);
        ThrowsUtils.throwIf(vo == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        // 作者专属入口（创作台/整书创作/全书导出）的可见性依据：本端点在公开白名单内，
        // 拦截器不设上下文，必须先由 request 的可选登录态解析用户，再判断归属
        vo.setOwned(ownership.isOwnedBook(bookId, resolveOptionalUserId(request)));
        // 未发布（无可读章节）的作品仅作者可见；已发布作品登录/游客均可读。
        // 本端点在公开白名单内（拦截器不设上下文），作者校验用可选登录态解析；
        // 非作者访问未发布作品统一 404，不泄露其存在性。
        if (bookChapterService.listReadable(bookId).isEmpty()) {
            Long userId = resolveOptionalUserId(request);
            if (userId == null) {
                // 终审 Minor：带令牌但解析失败（多为过期）回 NOT_LOGIN 触发前端刷新重放，
                // 作者预览未发布作品在续期后恢复；完全匿名仍回 404 不泄露存在性。
                String header = request == null ? null : request.getHeader("Authorization");
                if (header != null && !header.isBlank()) {
                    throw new com.linpj.novel.create.common.exception.BusinessException(
                            ErrorCode.NOT_LOGIN_ERROR, "登录已过期");
                }
                throw new com.linpj.novel.create.common.exception.BusinessException(
                        ErrorCode.NOT_FOUND_ERROR, "作品不存在");
            }
            try {
                ownership.requireOwnedBook(bookId, userId);
            } catch (com.linpj.novel.create.common.exception.BusinessException e) {
                throw new com.linpj.novel.create.common.exception.BusinessException(
                        ErrorCode.NOT_FOUND_ERROR, "作品不存在");
            }
        }
        return ResultUtils.success(vo);
    }

}
