package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.plan.DialogueService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunActivityService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunStreamHub;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

/** 书籍创建运行控制器 */
@RestController
@RequestMapping("/books/{bookId}/creation/runs")
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookCreationRunController {
    /** 书籍创建运行服务 */
    private final BookCreationRunService runs;
    /** 所有权 */
    private final BookOwnershipService ownership;
    /** 采纳 */
    private final BookAdoptionService adoption;
    /** 作者请求 */
    private final AuthorRequestService authorRequests;
    /** 计划提议 */
    private final PlanProposalService planProposals;
    /** 评审 */
    private final BookVolumeReviewService reviews;
    /** 连续性 */
    private final BookContinuityService continuity;
    /** 书籍运行Activity服务 */
    private final BookRunActivityService activity;
    /** 对话 */
    private final DialogueService dialogue;
    /** 整书 run 级 SSE 流枢纽（setter 注入，兼容既有 9 参构造器） */
    private BookRunStreamHub streamHub;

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

    @Autowired(required = false)
    public void setStreamHub(BookRunStreamHub streamHub) {
        this.streamHub = streamHub;
    }

    /** 创建 */
    @PostMapping
    public BaseResponse<BookCreationRunVo.Summary> create(@PathVariable long bookId,
                                                         @RequestBody BookCreationRunRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.create(bookId, request));
    }

    /** 列出 */
    @GetMapping
    public BaseResponse<List<BookCreationRunVo.Summary>> list(@PathVariable long bookId,
                                                             @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.list(bookId, limit));
    }

    /** 获取 */
    @GetMapping("/{runId}")
    public BaseResponse<BookCreationRunVo> get(@PathVariable long bookId, @PathVariable long runId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.get(bookId, runId));
    }

    /** 订阅整书任务实时 SSE 流（受 AuthInterceptor 与书/run 归属双重校验保护）。 */
    @GetMapping(value = "/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@PathVariable long bookId, @PathVariable long runId) {
        ownership.requireOwnedBook(bookId);
        runs.requireOwnedRun(bookId, runId);
        if (streamHub == null) {
            return Flux.empty();
        }
        return streamHub.subscribe(runId);
    }

    /** 查询指定 run 下未通过且未裁定的连续性问题轻量摘要。 */
    @GetMapping("/{runId}/issues")
    public BaseResponse<List<BookCreationRunVo.PendingIssue>> issues(@PathVariable long bookId,
                                                                     @PathVariable long runId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.listPendingIssues(bookId, runId));
    }

    /** 决策 */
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

    /** 采纳 */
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

    /** 候选 */
    @GetMapping("/{runId}/chapters/{chapterKey}")
    public BaseResponse<BookCreationRunVo.Candidate> candidate(@PathVariable long bookId, @PathVariable long runId,
                                                              @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.candidate(bookId, runId, chapterKey));
    }

    /** 重试章节 */
    @PostMapping("/{runId}/chapters/{chapterKey}/retry")
    public BaseResponse<BookCreationRunVo.Summary> retryChapter(@PathVariable long bookId, @PathVariable long runId,
                                                                  @PathVariable UUID chapterKey,
                                                                  @RequestBody ChapterRetry request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.retryChapter(bookId, runId, chapterKey, request));
    }

    /** 重写影响 */
    @GetMapping("/{runId}/chapters/{chapterKey}/rewrite-impact")
    public BaseResponse<BookCreationRunVo.RewriteImpact> rewriteImpact(@PathVariable long bookId, @PathVariable long runId,
                                                                      @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.rewriteImpact(bookId, runId, chapterKey));
    }

    /** 卡片 */
    @GetMapping("/{runId}/chapters/{chapterKey}/cards")
    public BaseResponse<List<BookCreationRunVo.ExecutionCard>> cards(@PathVariable long bookId,
                                                                     @PathVariable long runId,
                                                                     @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.cards(bookId, runId, chapterKey));
    }

    /** 历史 */
    @GetMapping("/{runId}/chapters/{chapterKey}/candidates")
    public BaseResponse<List<BookCreationRunVo.CandidateVersion>> history(@PathVariable long bookId, @PathVariable long runId,
                                                                          @PathVariable UUID chapterKey) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.history(bookId, runId, chapterKey));
    }

    /** 历史候选 */
    @GetMapping("/{runId}/chapters/{chapterKey}/candidates/{candidateId}")
    public BaseResponse<BookCreationRunVo.Candidate> historicalCandidate(@PathVariable long bookId, @PathVariable long runId,
                                                                        @PathVariable UUID chapterKey,
                                                                        @PathVariable long candidateId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.historicalCandidate(bookId, runId, chapterKey, candidateId));
    }

    /** 作者请求 */
    @GetMapping("/{runId}/author-requests")
    public BaseResponse<List<BookCreationAuthorRequestVo>> authorRequests(@PathVariable long bookId,
                                                                          @PathVariable long runId,
                                                                          @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(authorRequests.list(bookId, runId, limit));
    }

    /** respond */
    @PostMapping("/{runId}/author-requests/{requestId}/respond")
    public BaseResponse<BookCreationAuthorRequestVo> respond(@PathVariable long bookId, @PathVariable long runId,
                                                             @PathVariable UUID requestId,
                                                             @RequestBody BookCreationAuthorRequestReply reply) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(authorRequests.respond(bookId, runId, requestId, reply));
    }

    /** 对话 */
    @GetMapping("/{runId}/dialogue")
    public BaseResponse<BookCreationDialogueVo> dialogue(@PathVariable long bookId, @PathVariable long runId,
                                                        @RequestParam(defaultValue = "100") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(dialogue.get(bookId, runId, limit));
    }

    /** 帖子对话消息 */
    @PostMapping("/{runId}/dialogue/messages")
    public BaseResponse<BookCreationDialogueMessageVo> postDialogueMessage(@PathVariable long bookId,
                                                                           @PathVariable long runId,
                                                                           @RequestBody BookCreationDialogueMessageRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(dialogue.postMessage(bookId, runId, request));
    }

    /** 提议 */
    @GetMapping("/{runId}/proposals")
    public BaseResponse<List<BookCreationPlanProposalVo>> proposals(@PathVariable long bookId,
                                                                    @PathVariable long runId,
                                                                    @RequestParam(defaultValue = "50") int limit) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(planProposals.list(bookId, runId, limit));
    }

    /** 解析 */
    @PostMapping("/{runId}/proposals/{proposalId}/resolve")
    public BaseResponse<BookCreationPlanProposalVo> resolve(@PathVariable long bookId, @PathVariable long runId,
                                                            @PathVariable UUID proposalId,
                                                            @RequestBody BookCreationProposalResolveRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(planProposals.resolve(bookId, runId, proposalId, request));
    }

    /** 解析问题 */
    @PostMapping("/{runId}/chapters/{chapterKey}/issues/{issueId}/resolve")
    public BaseResponse<Void> resolveIssue(@PathVariable long bookId, @PathVariable long runId,
                                           @PathVariable UUID chapterKey, @PathVariable String issueId,
                                           @RequestBody BookCreationIssueResolveRequest request) {
        ownership.requireOwnedBook(bookId);
        continuity.adjudicate(bookId, runId, chapterKey, issueId, request);
        return ResultUtils.success(null);
    }

    /** 解析问题 */
    @PostMapping("/{runId}/issues/resolve")
    public BaseResponse<Integer> resolveIssues(@PathVariable long bookId, @PathVariable long runId,
                                               @RequestBody com.linpj.novel.create.module.creation.pojo.BookCreationIssueBatchResolveRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(continuity.adjudicateBatch(bookId, runId, request));
    }

    /** 创建评审 */
    @PostMapping("/{runId}/review")
    public BaseResponse<BookVolumeReviewVo> createReview(@PathVariable long bookId, @PathVariable long runId,
                                                         @RequestBody(required = false) BookVolumeReviewRequest request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(reviews.createManual(bookId, runId, request).review());
    }

    /** 评审 */
    @GetMapping("/{runId}/review")
    public BaseResponse<BookVolumeReviewVo> review(@PathVariable long bookId, @PathVariable long runId) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(reviews.latest(runId));
    }

    /** 暂停 */
    @PostMapping("/{runId}/pause")
    public BaseResponse<BookCreationRunVo.Summary> pause(@PathVariable long bookId, @PathVariable long runId,
                                                         @RequestBody Transition request) {
        return change(bookId, runId, Operation.PAUSE, request);
    }

    /** 恢复执行 */
    @PostMapping("/{runId}/resume")
    public BaseResponse<BookCreationRunVo.Summary> resume(@PathVariable long bookId, @PathVariable long runId,
                                                          @RequestBody Transition request) {
        return change(bookId, runId, Operation.RESUME, request);
    }

    /** 取消 */
    @PostMapping("/{runId}/cancel")
    public BaseResponse<BookCreationRunVo.Summary> cancel(@PathVariable long bookId, @PathVariable long runId,
                                                          @RequestBody Transition request) {
        return change(bookId, runId, Operation.CANCEL, request);
    }

    /** 基于最新正文重建任务：重建续写基线与确认版规划，取消旧任务并按剩余章节新建任务。 */
    @PostMapping("/{runId}/rebuild")
    public BaseResponse<BookCreationRunVo.Summary> rebuild(@PathVariable long bookId, @PathVariable long runId,
                                                           @RequestBody BookCreationRunRequest.Rebuild request) {
        ownership.requireOwnedBook(bookId);
        return ResultUtils.success(runs.rebuild(bookId, runId, request));
    }

    /** 变更 */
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
