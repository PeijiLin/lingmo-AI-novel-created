package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.creation.bookcreation.chapter.BookBibleService;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;
import com.linpj.novel.create.module.creation.pojo.BookBibleVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 设定集（Story Bible）接口（P1）：生成 / 编辑 / 确认 / 应用 / 查询。
 */
@RestController
@RequestMapping("/books/{bookId}/creation/bible")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookBibleController {

    /** 设定集 */
    private final BookBibleService bibles;
    /** 所有权 */
    private final BookOwnershipService ownership;

    public BookBibleController(BookBibleService bibles, BookOwnershipService ownership) {
        this.bibles = bibles;
        this.ownership = ownership;
    }

    /** AI 生成设定集草稿（异步，返回 GENERATING 新修订）。 */
    @PostMapping("/generate")
    public BaseResponse<BookBibleVo> generate(@PathVariable long bookId,
                                              @RequestBody(required = false) Map<String, String> request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.generate(bookId, request == null ? null : request.get("hint")));
    }

    /** 最新 */
    @GetMapping("/latest")
    public BaseResponse<BookBibleVo> latest(@PathVariable long bookId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.latest(bookId));
    }

    /** 列出 */
    @GetMapping
    public BaseResponse<List<BookBibleVo>> list(@PathVariable long bookId,
                                                @RequestParam(defaultValue = "20") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.list(bookId, limit));
    }

    /** 获取 */
    @GetMapping("/{bibleId}")
    public BaseResponse<BookBibleVo> get(@PathVariable long bookId, @PathVariable long bibleId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.get(bookId, bibleId));
    }

    /** 编辑草稿（乐观锁 expectedVersion）。 */
    @PutMapping("/{bibleId}")
    public BaseResponse<BookBibleVo> edit(@PathVariable long bookId, @PathVariable long bibleId,
                                          @RequestBody EditRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.edit(bookId, bibleId, request.expectedVersion(), request.content()));
    }

    /** 确认草稿（DRAFT → CONFIRMED）。 */
    @PostMapping("/{bibleId}/confirm")
    public BaseResponse<BookBibleVo> confirm(@PathVariable long bookId, @PathVariable long bibleId,
                                             @RequestBody ConfirmRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.confirm(bookId, bibleId, request.expectedVersion()));
    }

    /** 应用：人物→角色卡、关系→关系边、设定→正典页、世界观→作品信息（幂等，回执见 appliedReport）。 */
    @PostMapping("/{bibleId}/apply")
    public BaseResponse<BookBibleVo> apply(@PathVariable long bookId, @PathVariable long bibleId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(bibles.apply(bookId, bibleId));
    }

    /** Edit请求记录类 */
    public record EditRequest(long expectedVersion, BookBibleContent content) {
    }

    /** 确认请求记录类 */
    public record ConfirmRequest(long expectedVersion) {
    }
}
