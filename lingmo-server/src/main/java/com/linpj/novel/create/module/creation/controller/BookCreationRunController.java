package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.plan.DialogueService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunActivityService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookAdoptionService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService.Operation;
import com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.pojo.BookCreationAuthorRequestReply;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueMessageRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationIssueResolveRequest;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationProposalResolveRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.Transition;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.ChapterRetry;
import com.linpj.novel.create.module.creation.pojo.BookCreationAuthorRequestVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueMessageVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationDirectorDecisionVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationPlanProposalVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import com.linpj.novel.create.module.creation.pojo.BookRunActivityVo;
import com.linpj.novel.create.module.creation.pojo.BookVolumeReviewVo;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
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
    private final AuthorRequestService authorRequests;
    private final PlanProposalService planProposals;
    private final BookVolumeReviewService reviews;
    private final BookContinuityService continuity;
    private final BookRunActivityService activity;
    private final DialogueService dialogue;

    public BookCreationRunController(BookCreationRunService runs, BookOwnershipService ownership,
                                     BookAdoptionService adoption, AuthorRequestService authorRequests,
                                     PlanProposalService planProposals, BookVolumeReviewService reviews,
                                     BookContinuityService continuity, BookRunActivityService activity,
                                     DialogueService dialogue) {
        this.runs = runs;
        this.ownership = ownership;
        this.adoption = adoption;
        this.authorRequests = authorRequests;
        this.planProposals = planProposals;
        this.reviews = reviews;
        this.continuity = continuity;
        this.activity = activity;
        this.dialogue = dialogue;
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

    /** 任务活动：当前阶段/进度 + 阶段、工具、决策、正典、结算事件（只读，不改变任务）。 */
    @GetMapping("/{runId}/activity")
    public BaseResponse<BookRunActivityVo> runActivity(@PathVariable long bookId, @PathVariable long runId,
                                                       @RequestParam(defaultValue = "80") int limit,
                                                       @RequestParam(required = false) Integer chapterOrdinal) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(activity.get(bookId, runId, limit, chapterOrdinal));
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

    @GetMapping("/{runId}/chapters/{chapterKey}/cards")
    public BaseResponse<List<BookCreationRunVo.ExecutionCard>> cards(@PathVariable long bookId,
                                                                     @PathVariable long runId,
                                                                     @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.cards(bookId, runId, chapterKey));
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

    @GetMapping("/{runId}/author-requests")
    public BaseResponse<List<BookCreationAuthorRequestVo>> authorRequests(@PathVariable long bookId,
                                                                          @PathVariable long runId,
                                                                          @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(authorRequests.list(bookId, runId, limit));
    }

    @PostMapping("/{runId}/author-requests/{requestId}/respond")
    public BaseResponse<BookCreationAuthorRequestVo> respond(@PathVariable long bookId, @PathVariable long runId,
                                                             @PathVariable UUID requestId,
                                                             @RequestBody BookCreationAuthorRequestReply reply) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(authorRequests.respond(bookId, runId, requestId, reply));
    }

    @GetMapping("/{runId}/dialogue")
    public BaseResponse<BookCreationDialogueVo> dialogue(@PathVariable long bookId, @PathVariable long runId,
                                                        @RequestParam(defaultValue = "100") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(dialogue.get(bookId, runId, limit));
    }

    @PostMapping("/{runId}/dialogue/messages")
    public BaseResponse<BookCreationDialogueMessageVo> postDialogueMessage(@PathVariable long bookId,
                                                                           @PathVariable long runId,
                                                                           @RequestBody BookCreationDialogueMessageRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(dialogue.postMessage(bookId, runId, request));
    }

    @GetMapping("/{runId}/proposals")
    public BaseResponse<List<BookCreationPlanProposalVo>> proposals(@PathVariable long bookId,
                                                                    @PathVariable long runId,
                                                                    @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(planProposals.list(bookId, runId, limit));
    }

    @PostMapping("/{runId}/proposals/{proposalId}/resolve")
    public BaseResponse<BookCreationPlanProposalVo> resolve(@PathVariable long bookId, @PathVariable long runId,
                                                            @PathVariable UUID proposalId,
                                                            @RequestBody BookCreationProposalResolveRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(planProposals.resolve(bookId, runId, proposalId, request));
    }

    @PostMapping("/{runId}/chapters/{chapterKey}/issues/{issueId}/resolve")
    public BaseResponse<Void> resolveIssue(@PathVariable long bookId, @PathVariable long runId,
                                           @PathVariable UUID chapterKey, @PathVariable String issueId,
                                           @RequestBody BookCreationIssueResolveRequest request) {
        ownership.requireOwnedBook(bookId);
        continuity.adjudicate(bookId, runId, chapterKey, issueId, request);
        return ResultUtils.success(null);
    }

    @PostMapping("/{runId}/issues/resolve")
    public BaseResponse<Integer> resolveIssues(@PathVariable long bookId, @PathVariable long runId,
                                               @RequestBody com.linpj.novel.create.module.creation.pojo.BookCreationIssueBatchResolveRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(continuity.adjudicateBatch(bookId, runId, request));
    }

    @PostMapping("/{runId}/review")
    public BaseResponse<BookVolumeReviewVo> createReview(@PathVariable long bookId, @PathVariable long runId,
                                                         @RequestBody(required = false) BookVolumeReviewRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(reviews.createManual(bookId, runId, request).review());
    }

    @GetMapping("/{runId}/review")
    public BaseResponse<BookVolumeReviewVo> review(@PathVariable long bookId, @PathVariable long runId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(reviews.latest(runId));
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
