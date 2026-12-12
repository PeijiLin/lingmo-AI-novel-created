package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.context.UserStatusContext;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.mapper.novel.AuthorRequestMapper;
import com.linpj.novel.create.mapper.novel.AuthorRequestMapper.NewRequest;
import com.linpj.novel.create.mapper.novel.AuthorRequestMapper.Row;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper;
import com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Run;
import com.linpj.novel.create.pojo.dto.BookCreationAuthorRequestReply;
import com.linpj.novel.create.pojo.pipeline.BookCreationAction;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext.AuthorReply;
import com.linpj.novel.create.pojo.pipeline.BookCreationDecisionContext.ReplyType;
import com.linpj.novel.create.pojo.vo.BookCreationAuthorRequestVo;
import com.linpj.novel.create.service.NotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.linpj.novel.create.bookcreation.BookCreationContextService.conflict;
import static com.linpj.novel.create.bookcreation.BookRunAdvancer.requireWrite;

/**
 * A4 作者卡点服务：问询/重写授权的持久化、答复、消费与过期。
 *
 * <p>答复只经专用接口生效（普通 /resume 不构成授权）；答复与应用在同一事务校验任务状态、
 * 请求版本、候选/尝试/快照；重复答复幂等返回，过期答复拒绝。
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class AuthorRequestService {
    public static final String QUESTION = "QUESTION";
    public static final String REWRITE_AUTHORIZATION = "REWRITE_AUTHORIZATION";
    public static final String ANSWER = "ANSWER";
    public static final String APPROVE = "APPROVE";
    public static final String REJECT = "REJECT";
    private static final int MAX_TEXT = 2000;

    private final AuthorRequestMapper requests;
    private final BookCreationRunMapper runs;
    private final BookCreationExecution executions;
    private final BookRunWakeup wakeup;

    public AuthorRequestService(AuthorRequestMapper requests, BookCreationRunMapper runs,
                                BookCreationExecution executions, BookRunWakeup wakeup) {
        this.requests = requests;
        this.runs = runs;
        this.executions = executions;
        this.wakeup = wakeup;
    }

    /** T7 站内通知（setter 注入；未注入时跳过，不影响卡点事务） */
    private NotificationService notificationService;

    @Autowired
    public void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    private void notifyAuthorQuestion(long bookId, String type, String question, String requestId) {
        if (notificationService == null) return;
        try {
            String title = QUESTION.equals(type) ? "导演需要你的答复" : "需要你的重写授权";
            // 终审 Important-3：链接携带卡点请求标识，落页后可核对是否已失效
            String link = "/creation/" + bookId + "?authorRequest=" + requestId;
            notificationService.notifyBookAuthor(bookId, type, title, question, link);
        } catch (RuntimeException e) {
            log.warn("卡点通知写入失败（不阻断卡点事务）: bookId={}, type={}, error={}", bookId, type, e.getMessage());
        }
    }

    /** 导演回合停车时创建卡点（与决策同事务）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long createFromDirector(Run run, long decisionId, long executionTaskId, int round,
                                   ValidatedCreationAction action, String inputFingerprint) {
        String type = action.action() == BookCreationAction.ASK_AUTHOR ? QUESTION : REWRITE_AUTHORIZATION;
        String question;
        Long candidateId = null;
        String chapterKey = null;
        if (action.action() == BookCreationAction.ASK_AUTHOR) {
            question = text(action.payload(), "question");
        } else {
            chapterKey = action.targetChapterKey() == null ? null : action.targetChapterKey().toString();
            var chapter = chapter(run.id(), chapterKey);
            if (chapter == null || chapter.candidateId() == null
                    || !Objects.equals(chapter.attempt(), action.candidateRevision())) {
                throw conflict("目标候选已变化，无法请求重写授权");
            }
            candidateId = chapter.candidateId();
            String feedback = text(action.payload(), "feedback");
            question = "是否授权重写第 " + chapter.ordinal() + " 章（候选 " + candidateId + "）？"
                    + (feedback == null ? "" : "反馈：" + feedback);
        }
        String requestId = requestId(run.id(), round, type);
        Long id = requests.insert(new NewRequest(run.id(), decisionId, "DIRECTOR", executionTaskId, null, null,
                null, null, null, candidateId, chapterKey, requestId, type, question,
                Objects.toString(inputFingerprint, "")));
        if (id == null) {
            Row existing = requests.findByRequestId(requestId);
            if (existing == null) {
                throw new IllegalStateException("作者请求未写入");
            }
            return existing.id();
        }
        notifyAuthorQuestion(run.bookId(), type, question, requestId);
        return id;
    }

    /**
     * 答复导演或章内卡点。
     *
     * <p>导演卡点答复后父任务回 QUEUED 进入下一回合；章内卡点答复后重开发原执行任务，
     * 由带答复的步账重放恢复原节点（不重置预算）。
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BookCreationAuthorRequestVo respond(long bookId, long runId, UUID requestId,
                                               BookCreationAuthorRequestReply reply) {
        validateReply(reply);
        Run run = runs.lockOwned(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        Row row = requests.lockPending(bookId, runId, requestId == null ? null : requestId.toString());
        if (row == null) {
            throw missing("作者请求不存在");
        }
        if (!"PENDING".equals(row.status())) {
            if (List.of("ANSWERED", "CONSUMED").contains(row.status())
                    && reply.replyType().equals(row.replyType()) && Objects.equals(reply.text(), row.replyText())) {
                return view(row);
            }
            throw conflict("作者请求已处理或已失效");
        }
        if (row.version() != reply.expectedVersion()) {
            throw conflict("作者请求版本已变化，请刷新后重试");
        }
        if (QUESTION.equals(row.requestType()) && !ANSWER.equals(reply.replyType())) {
            throw invalid("普通问询只能回答");
        }
        if (REWRITE_AUTHORIZATION.equals(row.requestType())
                && !List.of(APPROVE, REJECT).contains(reply.replyType())) {
            throw invalid("重写授权只能同意或拒绝");
        }
        if (reply.candidateId() != null && !reply.candidateId().equals(row.candidateId())) {
            throw conflict("绑定的候选版本已变化");
        }
        requireActive(run, row);
        Long userId = UserStatusContext.getCurrentUserId();
        if (requests.answer(row.id(), row.version(), reply.replyType(), reply.text(), userId) != 1) {
            throw conflict("作者请求已被其他操作处理");
        }
        if (row.executionTaskId() == null || "DIRECTOR".equals(row.originRole())) {
            requireWrite(runs.transition(run.id(), run.version(), "QUEUED", null, null));
            wakeup.afterTransition(run.id(), run.version() + 1);
        } else {
            executions.resumeSuspended(row.executionTaskId());
        }
        return view(requests.findByRequestId(row.requestId()));
    }

    /** 章内 ask_human 停车：持久化请求（与挂起章任务同事务，稳定 requestId 幂等）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createFromChapter(long runId, long taskId, String chapterKey, int attempt, long snapshotId,
                                  BookAgentStrictOutcomes.WaitingAuthorException waiting) {
        if (waiting.requestId() == null || waiting.requestId().isBlank()) {
            throw new IllegalStateException("作者请求缺少稳定 ID");
        }
        Long id = requests.insert(new NewRequest(runId, null, Objects.toString(waiting.originRole(), "UNKNOWN"),
                taskId, waiting.nodeId(), null, attempt, snapshotId, waiting.stepNo(), null, chapterKey,
                waiting.requestId(), QUESTION, waiting.question(), ""));
        if (id == null && requests.findByRequestId(waiting.requestId()) == null) {
            throw new IllegalStateException("作者请求未写入");
        }
    }

    /** 章内续跑时注入的答复文本（只读；未答复或已消费返回 null）。 */
    public String replyForResume(String requestId) {
        Row row = requests.findByRequestId(requestId);
        if (row == null || !"ANSWERED".equals(row.status()) || row.consumedAt() != null) {
            return null;
        }
        return "作者答复（" + row.replyType() + "）：" + Objects.toString(row.replyText(), "");
    }

    public void consumeForTask(long taskId) {
        requests.markConsumedByTask(taskId);
    }

    /** 作者已批准且未消费的重写授权（执行器二次校验后只派发一次）。 */
    public boolean approvedRewrite(long runId, String chapterKey, long candidateId) {
        return chapterKey != null
                && requests.findApprovedRewrite(runId, chapterKey, candidateId) != null;
    }

    /** 导演下一回合可见的未消费答复（消费发生在下一决策成功提交时）。 */
    public AuthorReply pendingReply(long runId) {
        Row row = requests.findAnswered(runId);
        if (row == null || row.replyType() == null) {
            return null;
        }
        return new AuthorReply(UUID.fromString(row.requestId()), ReplyType.valueOf(row.replyType()), row.replyText());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(long runId) {
        requests.markConsumedByRun(runId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void expire(long runId) {
        requests.expire(runId);
    }

    public List<BookCreationAuthorRequestVo> list(long bookId, long runId, int limit) {
        if (limit < 1 || limit > 100) {
            throw invalid("作者请求列表数量必须在 1 到 100 之间");
        }
        if (runs.find(bookId, runId) == null) {
            throw missing("整书任务不存在");
        }
        return requests.listByRun(runId, limit).stream().map(AuthorRequestService::view).toList();
    }

    private void requireActive(Run run, Row row) {
        // 导演回合停车（A7 真实复跑暴露）：请求虽带导演执行任务 ID，但运行态是 WAITING_CONFIRMATION；
        // 按 originRole 区分校验，否则导演问询永远无法答复。
        if ("DIRECTOR".equals(row.originRole())) {
            if (!"WAITING_CONFIRMATION".equals(run.status())
                    || !( "AUTHOR_QUESTION".equals(run.waitingReason())
                    || "REWRITE_AUTHORIZATION".equals(run.waitingReason()))) {
                requests.expire(run.id());
                throw conflict("整书任务已不等待作者处理，请求已失效");
            }
            if (row.candidateId() != null) {
                var chapter = chapter(run.id(), row.chapterKey());
                if (chapter == null || !row.candidateId().equals(chapter.candidateId())) {
                    requests.expire(run.id());
                    throw conflict("绑定候选已变化，请等待导演重新请求");
                }
            }
            return;
        }
        if (row.executionTaskId() == null) {
            if (!"WAITING_CONFIRMATION".equals(run.status())) {
                requests.expire(run.id());
                throw conflict("整书任务已不等待作者处理，请求已失效");
            }
            if (row.candidateId() != null) {
                var chapter = chapter(run.id(), row.chapterKey());
                if (chapter == null || !row.candidateId().equals(chapter.candidateId())) {
                    requests.expire(run.id());
                    throw conflict("绑定候选已变化，请等待导演重新请求");
                }
            }
            return;
        }
        if (!List.of("RUNNING", "PAUSING").contains(run.status())) {
            requests.expire(run.id());
            throw conflict("整书任务未在运行，请先继续任务再答复");
        }
        String params = executions.taskParams(row.executionTaskId());
        if (params == null) {
            requests.expire(run.id());
            throw conflict("原执行任务不存在，请求已失效");
        }
        BookChapterExecutionService.Binding binding;
        try {
            binding = BookChapterExecutionService.parse(params);
        } catch (BusinessException e) {
            requests.expire(run.id());
            throw conflict("原执行任务的快照绑定已失效");
        }
        if ((row.snapshotId() != null && row.snapshotId() != binding.snapshotId())
                || (row.attempt() != null && row.attempt() != binding.attempt())
                || (row.chapterKey() != null && !row.chapterKey().equals(binding.chapterKey().toString()))) {
            requests.expire(run.id());
            throw conflict("原执行任务的尝试或快照已变化，请求已失效");
        }
    }

    private com.linpj.novel.create.mapper.novel.BookCreationRunMapper.Chapter chapter(long runId, String chapterKey) {
        if (chapterKey == null) {
            return null;
        }
        return runs.chapters(runId).stream().filter(ch -> chapterKey.equals(ch.chapterKey())).findFirst().orElse(null);
    }

    private static void validateReply(BookCreationAuthorRequestReply reply) {
        if (reply == null || reply.expectedVersion() <= 0 || reply.replyType() == null
                || !List.of(ANSWER, APPROVE, REJECT).contains(reply.replyType())
                || (reply.text() != null && reply.text().length() > MAX_TEXT)) {
            throw invalid("答复参数无效");
        }
    }

    private static String text(com.google.gson.JsonObject payload, String field) {
        if (payload == null || !payload.has(field) || payload.get(field).isJsonNull()) {
            return null;
        }
        return payload.get(field).getAsString();
    }

    static String requestId(long runId, int round, String type) {
        return UUID.nameUUIDFromBytes(("book-author:" + runId + ":" + round + ":" + type)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    static BookCreationAuthorRequestVo view(Row row) {
        if (row == null) {
            return null;
        }
        return new BookCreationAuthorRequestVo(row.id(), row.requestId(), row.runId(), row.decisionId(),
                row.originRole(), row.executionTaskId(), row.nodeId(), row.attempt(), row.snapshotId(),
                row.suspendedStepNo(), row.candidateId(), row.requestType(), row.question(), row.status(),
                row.version(), row.replyType(), row.replyText(), row.repliedAt(), row.consumedAt(),
                row.createdAt());
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }

    private static BusinessException missing(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND_ERROR, message);
    }
}
