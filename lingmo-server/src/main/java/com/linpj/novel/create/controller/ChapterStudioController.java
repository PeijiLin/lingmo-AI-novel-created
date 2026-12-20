package com.linpj.novel.create.controller;

import com.linpj.novel.create.bookcreation.ChapterStudioService;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.pojo.dto.ChapterAdoptRequest;
import com.linpj.novel.create.pojo.dto.ChapterAnnotationRequest;
import com.linpj.novel.create.pojo.dto.ChapterDecisionRequest;
import com.linpj.novel.create.pojo.dto.ChapterReReviewRequest;
import com.linpj.novel.create.pojo.dto.ChapterWorkingCopyRequest;
import com.linpj.novel.create.pojo.vo.ChapterStudioVo;
import com.linpj.novel.create.service.BookOwnershipService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * 章节创作台（Phase 0）：一屏聚合读模型 + 可编辑工作副本保存。
 *
 * <p>实际路径受 servlet context-path=/api 影响，为
 * {@code /api/books/{bookId}/creation/runs/{runId}/chapters/{chapterKey}/studio}。
 */
@RestController
@RequestMapping("/books/{bookId}/creation/runs/{runId}/chapters/{chapterKey}/studio")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class ChapterStudioController {

    private final ChapterStudioService studio;
    private final BookOwnershipService ownership;

    public ChapterStudioController(ChapterStudioService studio, BookOwnershipService ownership) {
        this.studio = studio;
        this.ownership = ownership;
    }

    @GetMapping
    public BaseResponse<ChapterStudioVo> get(@PathVariable long bookId, @PathVariable long runId,
                                             @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.studio(bookId, runId, chapterKey));
    }

    @GetMapping("/references")
    public BaseResponse<List<ChapterStudioVo.Reference>> references(@PathVariable long bookId,
                                                                    @PathVariable long runId,
                                                                    @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.references(bookId, runId, chapterKey));
    }

    @PutMapping("/working-copy")
    public BaseResponse<ChapterStudioVo.WorkingCopy> saveWorkingCopy(@PathVariable long bookId,
                                                                     @PathVariable long runId,
                                                                     @PathVariable UUID chapterKey,
                                                                     @RequestBody ChapterWorkingCopyRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.saveWorkingCopy(bookId, runId, chapterKey, request,
                UserStatusContext.getCurrentUserId()));
    }

    @PostMapping("/decisions")
    public BaseResponse<ChapterStudioVo> decide(@PathVariable long bookId, @PathVariable long runId,
                                                @PathVariable UUID chapterKey,
                                                @RequestBody ChapterDecisionRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.decide(bookId, runId, chapterKey, request,
                UserStatusContext.getCurrentUserId()));
    }

    @PostMapping("/adopt")
    public BaseResponse<ChapterStudioVo> adopt(@PathVariable long bookId, @PathVariable long runId,
                                               @PathVariable UUID chapterKey,
                                               @RequestBody ChapterAdoptRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.adopt(bookId, runId, chapterKey, request));
    }

    @PostMapping("/annotations")
    public BaseResponse<ChapterStudioVo> annotate(@PathVariable long bookId, @PathVariable long runId,
                                                  @PathVariable UUID chapterKey,
                                                  @RequestBody ChapterAnnotationRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.annotate(bookId, runId, chapterKey, request,
                UserStatusContext.getCurrentUserId()));
    }

    @DeleteMapping("/annotations/{annotationId}")
    public BaseResponse<ChapterStudioVo> deleteAnnotation(@PathVariable long bookId, @PathVariable long runId,
                                                          @PathVariable UUID chapterKey,
                                                          @PathVariable long annotationId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.deleteAnnotation(bookId, runId, chapterKey, annotationId));
    }

    @PostMapping("/re-review")
    public BaseResponse<ChapterStudioVo> reReview(@PathVariable long bookId, @PathVariable long runId,
                                                  @PathVariable UUID chapterKey,
                                                  @RequestBody ChapterReReviewRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(studio.reReview(bookId, runId, chapterKey, request,
                UserStatusContext.getCurrentUserId()));
    }
}
