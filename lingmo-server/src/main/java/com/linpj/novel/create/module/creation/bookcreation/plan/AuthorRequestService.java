package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.google.gson.JsonElement;
import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper.NewRequest;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationAuthorRequestReply;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.AuthorReply;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext.ReplyType;
import com.linpj.novel.create.module.user.pojo.AuthorOption;
import com.linpj.novel.create.module.creation.pojo.BookCreationAuthorRequestVo;
import com.linpj.novel.create.module.user.service.NotificationService;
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

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;
import static com.linpj.novel.create.module.creation.bookcreation.run.BookRunAdvancer.requireWrite;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookChapterExecutionService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunWakeup;
import com.linpj.novel.create.module.creation.bookcreation.run.ValidatedCreationAction;

/**
 * A4 作者卡点服务：问询/重写授权的持久化、答复、消费与过期。
 *
 * <p>答复只经专用接口生效（普通 /resume 不构成授权）；答复与应用在同一事务校验任务状态、
 * 请求版本、候选/尝试/快照；重复答复幂等返回，过期答复拒绝。
 *
 * <p>HITL：问询可携带 2–4 个互斥选项（{@link AuthorOptions}）；待处理卡期间作者发送的对话消息
 * 在提交答复时一并并入 {@code replyText} 并回灌导演下一回合。
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class AuthorRequestService {
    /** QUESTION */
    public static final String QUESTION = "QUESTION";
    /** REWRITEAUTHORIZATION */
    public static final String REWRITE_AUTHORIZATION = "REWRITE_AUTHORIZATION";
    /** ANSWER */
    public static final String ANSWER = "ANSWER";
    /** APPROVE */
    public static final String APPROVE = "APPROVE";
    /** REJECT */
    public static final String REJECT = "REJECT";
    /** MAXTEXT */
    private static final int MAX_TEXT = 2000;
    /** MAXOPTIONID */
    private static final int MAX_OPTION_ID = 32;

    /** 请求 */
    private final AuthorRequestMapper requests;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 唤醒 */
    private final BookRunWakeup wakeup;
    /** 消息 */
    private final DialogueMessageMapper messages;

    public AuthorRequestService(AuthorRequestMapper requests, BookCreationRunMapper runs,
                                BookCreationExecution executions, BookRunWakeup wakeup,
                                DialogueMessageMapper messages) {
        this.requests = requests;
        this.runs = runs;
        this.executions = executions;
        this.wakeup = wakeup;
        this.messages = messages;
    }

    /** T7 站内通知（setter 注入；未注入时跳过，不影响卡点事务） */
    private NotificationService notificationService;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时不发布） */
    private BookRunEventPublisher eventPublisher;

    @Autowired
    public void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /** 通知作者Question */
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
        String intro = null;
        String options = null;
        boolean allowOther = true;
        Long candidateId = null;
        String chapterKey = null;
        if (action.action() == BookCreationAction.ASK_AUTHOR) {
            question = text(action.payload(), "question");
            intro = text(action.payload(), "message");
            JsonElement rawOptions = action.payload() == null ? null : action.payload().get("options");
            options = rawOptions == null || rawOptions.isJsonNull() ? null : rawOptions.toString();
            Boolean allow = bool(action.payload(), "allowOther");
            allowOther = allow == null || allow;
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
                Objects.toString(inputFingerprint, ""), intro, options, allowOther));
        if (id == null) {
            Row existing = requests.findByRequestId(requestId);
            if (existing == null) {
                throw new IllegalStateException("作者请求未写入");
            }
            return existing.id();
        }
        if (intro != null && !intro.isBlank()) {
            messages.insert(new DialogueMessageMapper.NewMessage(run.id(), UUID.randomUUID().toString(),
                    "DIRECTOR", intro, null, null, false));
        }
        notifyAuthorQuestion(run.bookId(), type, question, requestId);
        publishTodo(run.id(), type, requestId, question);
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
            if (List.of("ANSWERED", "CONSUMED").contains(row.status()) && sameAnswer(row, reply)) {
                return view(row);
            }
            throw conflict("作者请求已处理或已失效");
        }
        if (row.version() != reply.expectedVersion()) {
            throw conflict("作者请求版本已变化，请刷新后重试");
        }
        List<AuthorOption> options = AuthorOptions.parse(row.options());
        String chosen = normalize(reply.optionId());
        validateTypeAndOption(row, reply, options, chosen);
        if (reply.candidateId() != null && !reply.candidateId().equals(row.candidateId())) {
            throw conflict("绑定的候选版本已变化");
        }
        requireActive(run, row);
        String merged = mergeUndelivered(runId, reply.text());
        if (merged != null && merged.length() > MAX_TEXT) {
            throw invalid("答复内容过长（含对话补充合计最多 " + MAX_TEXT + " 字符）");
        }
        validateContent(row, merged, options, chosen);
        Long userId = UserStatusContext.getCurrentUserId();
        if (requests.answer(row.id(), row.version(), reply.replyType(), merged, chosen, userId) != 1) {
            throw conflict("作者请求已被其他操作处理");
        }
        if (row.executionTaskId() == null || "DIRECTOR".equals(row.originRole())) {
            requireWrite(runs.transition(run.id(), run.version(), "QUEUED", null, null));
            wakeup.afterTransition(run.id(), run.version() + 1);
            publishRunStatus(run.id(), "QUEUED", null);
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
                waiting.requestId(), QUESTION, waiting.question(), "", null, null, true));
        if (id == null) {
            if (requests.findByRequestId(waiting.requestId()) == null) {
                throw new IllegalStateException("作者请求未写入");
            }
            return;
        }
        publishTodo(runId, QUESTION, waiting.requestId(), waiting.question());
    }

    /** 章内续跑时注入的答复文本（只读；未答复或已消费返回 null）。 */
    public String replyForResume(String requestId) {
        Row row = requests.findByRequestId(requestId);
        if (row == null || !"ANSWERED".equals(row.status()) || row.consumedAt() != null) {
            return null;
        }
        return "作者答复（" + row.replyType() + "）：" + Objects.toString(row.replyText(), "");
    }

    /** consume任务 */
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
        List<AuthorOption> options = AuthorOptions.parse(row.options());
        AuthorOption chosen = AuthorOptions.find(options, row.replyOptionId());
        return new AuthorReply(UUID.fromString(row.requestId()), ReplyType.valueOf(row.replyType()),
                row.replyText(), row.replyOptionId(), chosen == null ? null : chosen.label());
    }

    /** consume */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(long runId) {
        requests.markConsumedByRun(runId);
    }

    /** 过期 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void expire(long runId) {
        requests.expire(runId);
    }

    /** 列出 */
    public List<BookCreationAuthorRequestVo> list(long bookId, long runId, int limit) {
        if (limit < 1 || limit > 100) {
            throw invalid("作者请求列表数量必须在 1 到 100 之间");
        }
        if (runs.find(bookId, runId) == null) {
            throw missing("整书任务不存在");
        }
        return requests.listByRun(runId, limit).stream().map(AuthorRequestService::view).toList();
    }

    /** 确保有效 */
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

    /** 章节 */
    private com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter chapter(long runId, String chapterKey) {
        if (chapterKey == null) {
            return null;
        }
        return runs.chapters(runId).stream().filter(ch -> chapterKey.equals(ch.chapterKey())).findFirst().orElse(null);
    }

    /** 校验回复 */
    private static void validateReply(BookCreationAuthorRequestReply reply) {
        if (reply == null || reply.expectedVersion() <= 0 || reply.replyType() == null
                || !List.of(ANSWER, APPROVE, REJECT).contains(reply.replyType())
                || (reply.text() != null && reply.text().length() > MAX_TEXT)
                || (reply.optionId() != null && reply.optionId().length() > MAX_OPTION_ID)) {
            throw invalid("答复参数无效");
        }
    }

    /** 校验类型选项 */
    private static void validateTypeAndOption(Row row, BookCreationAuthorRequestReply reply,
                                              List<AuthorOption> options, String chosen) {
        if (QUESTION.equals(row.requestType())) {
            if (!ANSWER.equals(reply.replyType())) {
                throw invalid("普通问询只能回答");
            }
            boolean hasOptions = options != null && !options.isEmpty();
            if (hasOptions) {
                if (chosen != null) {
                    if (AuthorOptions.find(options, chosen) == null) {
                        throw invalid("所选选项无效");
                    }
                } else if (!row.allowOther()) {
                    throw invalid("该问题需要选择一个选项");
                }
            } else if (chosen != null) {
                throw invalid("该问询不支持选项");
            }
            return;
        }
        if (!List.of(APPROVE, REJECT).contains(reply.replyType())) {
            throw invalid("重写授权只能同意或拒绝");
        }
        if (chosen != null) {
            throw invalid("重写授权不接受选项");
        }
    }

    /** 校验内容 */
    private static void validateContent(Row row, String merged, List<AuthorOption> options, String chosen) {
        if (!QUESTION.equals(row.requestType())) {
            return;
        }
        boolean hasOptions = options != null && !options.isEmpty();
        if ((hasOptions && chosen == null) || !hasOptions) {
            if (merged == null || merged.isBlank()) {
                throw invalid(hasOptions ? "选择其他时请填写说明" : "请填写答复内容");
            }
        }
    }

    /**
     * 把待处理卡期间未投递的作者对话消息并入最终答复文本，并在同一事务标记已投递。
     * 拼接规则与规划提案裁定共用 {@link DialogueService#joinUndelivered}。
     */
    private String mergeUndelivered(long runId, String directText) {
        List<DialogueMessageMapper.Row> pending = messages.findUndeliveredByRun(runId);
        String merged = DialogueService.joinUndelivered(directText, pending);
        if (pending != null && !pending.isEmpty()) {
            messages.markDeliveredByRun(runId);
        }
        return merged;
    }

    /** 幂等比较：去掉提交时并入的对话补充行后，与原始提交文本/选项逐项一致（空白文本归一为 null）。 */
    private static boolean sameAnswer(Row row, BookCreationAuthorRequestReply reply) {
        return reply.replyType().equals(row.replyType())
                && Objects.equals(normalize(reply.optionId()), normalize(row.replyOptionId()))
                && Objects.equals(directText(row.replyText()), normalize(reply.text()));
    }

    /** direct文本 */
    static String directText(String stored) {
        return DialogueService.directText(stored);
    }

    /** 规范化 */
    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** 文本 */
    private static String text(com.google.gson.JsonObject payload, String field) {
        if (payload == null || !payload.has(field) || payload.get(field).isJsonNull()
                || !payload.get(field).isJsonPrimitive()) {
            return null;
        }
        return payload.get(field).getAsString();
    }

    /** 布尔 */
    private static Boolean bool(com.google.gson.JsonObject payload, String field) {
        if (payload == null || !payload.has(field) || payload.get(field).isJsonNull()
                || !payload.get(field).isJsonPrimitive() || !payload.get(field).getAsJsonPrimitive().isBoolean()) {
            return null;
        }
        return payload.get(field).getAsBoolean();
    }

    /** 请求ID */
    static String requestId(long runId, int round, String type) {
        return UUID.nameUUIDFromBytes(("book-author:" + runId + ":" + round + ":" + type)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** 视图 */
    public static BookCreationAuthorRequestVo view(Row row) {
        if (row == null) {
            return null;
        }
        return new BookCreationAuthorRequestVo(row.id(), row.requestId(), row.runId(), row.decisionId(),
                row.originRole(), row.executionTaskId(), row.nodeId(), row.attempt(), row.snapshotId(),
                row.suspendedStepNo(), row.candidateId(), row.requestType(), row.question(), row.status(),
                row.version(), row.replyType(), row.replyText(), row.repliedAt(), row.consumedAt(),
                row.createdAt(), row.intro(), AuthorOptions.parse(row.options()), row.allowOther(),
                row.replyOptionId());
    }

    /** 无效 */
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }

    /** 缺失 */
    private static BusinessException missing(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND_ERROR, message);
    }

    private void publishTodo(long runId, String kind, String id, String summary) {
        if (eventPublisher == null) {
            return;
        }
        try {
            eventPublisher.publishTodo(runId, kind, id, summary);
        } catch (RuntimeException e) {
            log.warn("发布 run={} todo 事件失败，已忽略: {}", runId, e.getMessage());
        }
    }

    private void publishRunStatus(long runId, String status, String waitingReason) {
        if (eventPublisher == null) {
            return;
        }
        try {
            eventPublisher.publishRunStatus(runId, status, waitingReason);
        } catch (RuntimeException e) {
            log.warn("发布 run={} 状态事件失败，已忽略: {}", runId, e.getMessage());
        }
    }
}
