package com.linpj.novel.create.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.pojo.dto.CreateBookAddRequest;
import com.linpj.novel.create.pojo.dto.CreateBookPageRequest;
import com.linpj.novel.create.pojo.dto.CreateBookUpdateRequest;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.vo.BookInfoListVo;
import com.linpj.novel.create.pojo.vo.CreateBookVo;
import com.linpj.novel.create.service.BookInfoService;
import com.linpj.novel.create.service.BookOwnershipService;
import com.linpj.novel.create.service.CreateBookService;
import com.linpj.novel.create.utils.CommonHandle;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * @author HL
 */
@RestController
@RequestMapping("/creation")
public class CreationBookController {

    private final CreateBookService createBookService;
    private final BookInfoService bookInfoService;
    private final BookOwnershipService ownership;

    public CreationBookController(CreateBookService createBookService, BookInfoService bookInfoService,
                                  BookOwnershipService ownership) {
        this.createBookService = createBookService;
        this.bookInfoService = bookInfoService;
        this.ownership = ownership;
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
    public BaseResponse<Void> updateCreateBook(@RequestBody CreateBookUpdateRequest request) {
        ThrowsUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        CreateBook persisted = ownership.requireOwnedChapter(request.id());
        CreateBook update = new CreateBook();
        update.setId(persisted.getId());
        update.setBookId(persisted.getBookId());
        update.setTitle(request.title());
        update.setSynopsis(request.synopsis());
        update.setWordCount(request.wordCount());
        update.setContent(request.content());
        createBookService.updateCreateBook(update);
        return ResultUtils.success(null, "更新成功");
    }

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
    public BaseResponse<BookInfoListVo> queryBookInfoById(Long bookId) {
        ThrowsUtils.throwIf(CommonHandle.isNull(bookId), ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(bookInfoService.queryBookInfoById(bookId));
    }

}
