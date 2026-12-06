package com.linpj.novel.create.controller;

import com.linpj.novel.create.bookcreation.BookCreationRunService;
import com.linpj.novel.create.bookcreation.BookAdoptionService;
import com.linpj.novel.create.bookcreation.BookCreationRunService.Operation;
import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.dto.BookCreationRunRequest;
import com.linpj.novel.create.pojo.dto.BookAdoptionRequest;
import com.linpj.novel.create.pojo.dto.BookCreationRunRequest.Transition;
import com.linpj.novel.create.pojo.dto.BookCreationRunRequest.ChapterRetry;
import com.linpj.novel.create.pojo.vo.BookCreationDirectorDecisionVo;
import com.linpj.novel.create.pojo.vo.BookCreationRunVo;
import com.linpj.novel.create.pojo.vo.BookAdoptionVo;
import com.linpj.novel.create.service.BookOwnershipService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/books/{bookId}/creation/runs")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationRunController {
    private final BookCreationRunService runs;
    private final BookOwnershipService ownership;
    private final BookAdoptionService adoption;

    public BookCreationRunController(BookCreationRunService runs, BookOwnershipService ownership, BookAdoptionService adoption) {
        this.runs = runs;
        this.ownership = ownership;
        this.adoption = adoption;
    }

    @PostMapping
    public BaseResponse<BookCreationRunVo.Summary> create(@PathVariable long bookId,
                                                         @RequestBody BookCreationRunRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.create(bookId, request));
    }

    @GetMapping
    public BaseResponse<List<BookCreationRunVo.Summary>> list(@PathVariable long bookId,
                                                             @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.list(bookId, limit));
    }

    @GetMapping("/{runId}")
    public BaseResponse<BookCreationRunVo> get(@PathVariable long bookId, @PathVariable long runId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.get(bookId, runId));
    }

    @GetMapping("/{runId}/decisions")
    public BaseResponse<List<BookCreationDirectorDecisionVo>> decisions(@PathVariable long bookId,
                                                                        @PathVariable long runId,
                                                                        @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.decisions(bookId, runId, limit));
    }

    @PostMapping("/{runId}/adopt")
    public BaseResponse<BookAdoptionVo> adopt(@PathVariable long bookId, @PathVariable long runId,
                                             @RequestBody BookAdoptionRequest request) {
        for (int attempt = 0; ; attempt++) {
            try {
                return ResultUtils.success(adoption.adopt(bookId, runId, request));
            } catch (BookAdoptionService.Conflict e) {
                return new BaseResponse<>(e.getCode(), e.result(), e.getMessage());
            } catch (ConcurrencyFailureException e) {
                if (attempt > 0) {
                    String message = "作品正在更新，请刷新后重试";
                    var result = new BookAdoptionVo(null, List.of(),
                            List.of(new BookAdoptionVo.Conflict("CONCURRENT_UPDATE", null, null, null, null, message)));
                    return new BaseResponse<>(ErrorCode.CONFLICT_ERROR.getCode(), result, message);
                }
            }
        }
    }

    @GetMapping("/{runId}/chapters/{chapterKey}")
    public BaseResponse<BookCreationRunVo.Candidate> candidate(@PathVariable long bookId, @PathVariable long runId,
                                                              @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.candidate(bookId, runId, chapterKey));
    }

    @PostMapping("/{runId}/chapters/{chapterKey}/retry")
    public BaseResponse<BookCreationRunVo.Summary> retryChapter(@PathVariable long bookId, @PathVariable long runId,
                                                                  @PathVariable UUID chapterKey,
                                                                  @RequestBody ChapterRetry request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.retryChapter(bookId, runId, chapterKey, request));
    }

    @GetMapping("/{runId}/chapters/{chapterKey}/rewrite-impact")
    public BaseResponse<BookCreationRunVo.RewriteImpact> rewriteImpact(@PathVariable long bookId, @PathVariable long runId,
                                                                      @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.rewriteImpact(bookId, runId, chapterKey));
    }

    @GetMapping("/{runId}/chapters/{chapterKey}/candidates")
    public BaseResponse<List<BookCreationRunVo.CandidateVersion>> history(@PathVariable long bookId, @PathVariable long runId,
                                                                          @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.history(bookId, runId, chapterKey));
    }

    @GetMapping("/{runId}/chapters/{chapterKey}/candidates/{candidateId}")
    public BaseResponse<BookCreationRunVo.Candidate> historicalCandidate(@PathVariable long bookId, @PathVariable long runId,
                                                                        @PathVariable UUID chapterKey,
                                                                        @PathVariable long candidateId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.historicalCandidate(bookId, runId, chapterKey, candidateId));
    }

    @PostMapping("/{runId}/pause")
    public BaseResponse<BookCreationRunVo.Summary> pause(@PathVariable long bookId, @PathVariable long runId,
                                                         @RequestBody Transition request) {
        return change(bookId, runId, Operation.PAUSE, request);
    }

    @PostMapping("/{runId}/resume")
    public BaseResponse<BookCreationRunVo.Summary> resume(@PathVariable long bookId, @PathVariable long runId,
                                                          @RequestBody Transition request) {
        return change(bookId, runId, Operation.RESUME, request);
    }

    @PostMapping("/{runId}/cancel")
    public BaseResponse<BookCreationRunVo.Summary> cancel(@PathVariable long bookId, @PathVariable long runId,
                                                          @RequestBody Transition request) {
        return change(bookId, runId, Operation.CANCEL, request);
    }

    private BaseResponse<BookCreationRunVo.Summary> change(long bookId, long runId, Operation operation, Transition request) {
        ownership.requireOwnedBook(bookId);
        for (int attempt = 0; ; attempt++) {
            try {
                return ResultUtils.success(runs.change(bookId, runId, operation, request));
            } catch (ConcurrencyFailureException e) {
                if (attempt > 0) {
                    throw new BusinessException(ErrorCode.CONFLICT_ERROR, "整书任务正在更新，请刷新后重试");
                }
            }
        }
    }
}
