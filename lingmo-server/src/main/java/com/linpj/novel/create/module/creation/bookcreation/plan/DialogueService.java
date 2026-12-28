package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.common.context.UserStatusContext;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.AuthorRequestMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper;
import com.linpj.novel.create.module.creation.mapper.DialogueMessageMapper.NewMessage;
import com.linpj.novel.create.module.creation.mapper.PlanProposalMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueMessageRequest;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueMessageVo;
import com.linpj.novel.create.module.creation.pojo.BookCreationDialogueVo;
import com.linpj.novel.create.module.creation.pojo.DialogueItem;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService.conflict;

/**
 * HITL 对话时间线：按 run 聚合自由文字消息、作者卡点与规划提案，只读查询 + 待处理卡期间追加消息。
 *
 * <p>消息不触发模型回合；提交卡点答复时未投递的作者消息并入答复（见 {@link AuthorRequestService}）。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class DialogueService {
    /** MESSAGE */
    public static final String MESSAGE = "MESSAGE";
    /** AUTHORREQUEST */
    public static final String AUTHOR_REQUEST = "AUTHOR_REQUEST";
    /** PLANPROPOSAL */
    public static final String PLAN_PROPOSAL = "PLAN_PROPOSAL";
    /** AUTHOR */
    public static final String AUTHOR = "AUTHOR";
    /** DIALOGUELINE */
    public static final String DIALOGUE_LINE = "对话补充：";
    /** DIALOGUESEPARATOR */
    static final String DIALOGUE_SEPARATOR = "\n" + DIALOGUE_LINE;
    /** MAXCONTENT */
    private static final int MAX_CONTENT = 2000;
    /** MAXLIMIT */
    private static final int MAX_LIMIT = 200;

    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 请求 */
    private final AuthorRequestMapper requests;
    /** 提议 */
    private final PlanProposalMapper proposals;
    /** 消息 */
    private final DialogueMessageMapper messages;

    public DialogueService(BookCreationRunMapper runs, AuthorRequestMapper requests,
                           PlanProposalMapper proposals, DialogueMessageMapper messages) {
        this.runs = runs;
        this.requests = requests;
        this.proposals = proposals;
        this.messages = messages;
    }

    /** 一个任务的对话时间线：三类条目按 (createdAt, kind, id) 合并，返回最近 limit 条与当前待处理卡。 */
    public BookCreationDialogueVo get(long bookId, long runId, int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("对话列表数量必须在 1 到 " + MAX_LIMIT + " 之间");
        }
        if (runs.find(bookId, runId) == null) {
            throw missing("整书任务不存在");
        }
        List<DialogueItem> items = new ArrayList<>();
        List<DialogueMessageMapper.Row> messageRows = new ArrayList<>(messages.listByRun(runId, limit));
        Collections.reverse(messageRows);
        for (DialogueMessageMapper.Row row : messageRows) {
            items.add(new DialogueItem(MESSAGE, "msg-" + row.id(), row.createdAt(), row.sender(),
                    row.content(), null, null));
        }
        List<AuthorRequestMapper.Row> requestRows = new ArrayList<>(requests.listByRun(runId, limit));
        Collections.reverse(requestRows);
        for (AuthorRequestMapper.Row row : requestRows) {
            items.add(new DialogueItem(AUTHOR_REQUEST, "req-" + row.id(), row.createdAt(), null, null,
                    AuthorRequestService.view(row), null));
        }
        List<PlanProposalMapper.Row> proposalRows = new ArrayList<>(proposals.listByRun(runId, limit));
        Collections.reverse(proposalRows);
        for (PlanProposalMapper.Row row : proposalRows) {
            items.add(new DialogueItem(PLAN_PROPOSAL, "prop-" + row.id(), row.createdAt(), null, null,
                    null, PlanProposalService.view(row)));
        }
        items.sort(Comparator.comparing(DialogueItem::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingInt(item -> kindOrder(item.kind()))
                .thenComparing(DialogueItem::id, Comparator.nullsLast(Comparator.naturalOrder())));
        if (items.size() > limit) {
            items = new ArrayList<>(items.subList(items.size() - limit, items.size()));
        }
        return new BookCreationDialogueVo(items,
                AuthorRequestService.view(requests.findPending(runId)),
                PlanProposalService.view(proposals.findPending(runId)));
    }

    /** 待处理卡期间作者发消息；clientMessageId 幂等，只落库不唤醒回合。 */
    public BookCreationDialogueMessageVo postMessage(long bookId, long runId,
                                                     BookCreationDialogueMessageRequest request) {
        if (request == null || request.clientMessageId() == null
                || request.content() == null || request.content().isBlank()
                || request.content().length() > MAX_CONTENT) {
            throw invalid("消息参数无效（内容 1-" + MAX_CONTENT + " 字符，且需携带 clientMessageId）");
        }
        var run = runs.find(bookId, runId);
        if (run == null) {
            throw missing("整书任务不存在");
        }
        DialogueMessageMapper.Row existing = messages.findByClientMessageId(runId,
                request.clientMessageId().toString());
        if (existing != null) {
            return view(existing);
        }
        boolean waiting = "WAITING_CONFIRMATION".equals(run.status())
                && (requests.findPending(runId) != null || proposals.findPending(runId) != null);
        if (!waiting) {
            throw conflict("当前没有待你决定的问题，暂时不能给导演发消息");
        }
        String messageId = UUID.randomUUID().toString();
        Long authorId = UserStatusContext.getCurrentUserId();
        Long id = messages.insert(new NewMessage(runId, messageId, AUTHOR, request.content(),
                request.clientMessageId().toString(), authorId, false));
        if (id == null) {
            DialogueMessageMapper.Row duplicate = messages.findByClientMessageId(runId,
                    request.clientMessageId().toString());
            if (duplicate == null) {
                throw new IllegalStateException("对话消息未写入");
            }
            return view(duplicate);
        }
        DialogueMessageMapper.Row saved = messages.findByMessageId(messageId);
        if (saved == null) {
            throw new IllegalStateException("对话消息未写入");
        }
        return view(saved);
    }

    /**
     * 把待处理卡期间未投递的作者对话消息并入直接文本，并在同一事务标记已投递。
     * 直接文本保持原文，每条对话消息另起一行以 {@code 对话补充：} 为前缀；无未投递消息时原样返回。
     * 供作者卡点答复（{@link AuthorRequestService}）与规划提案裁定共用，避免两处合并规则分叉。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String mergeUndelivered(long runId, String directText) {
        List<DialogueMessageMapper.Row> pending = messages.findUndeliveredByRun(runId);
        String merged = joinUndelivered(directText, pending);
        if (pending != null && !pending.isEmpty()) {
            messages.markDeliveredByRun(runId);
        }
        return merged;
    }

    /** 直接文本 + 未投递对话消息的纯拼接（无待处理消息时直接文本空白归一为 null）。 */
    static String joinUndelivered(String directText, List<DialogueMessageMapper.Row> pending) {
        String direct = directText == null || directText.isBlank() ? null : directText;
        if (pending == null || pending.isEmpty()) {
            return direct;
        }
        StringBuilder merged = new StringBuilder();
        if (direct != null) {
            merged.append(direct);
        }
        for (DialogueMessageMapper.Row message : pending) {
            if (merged.length() > 0) {
                merged.append('\n');
            }
            merged.append(DIALOGUE_LINE).append(message.content());
        }
        return merged.toString();
    }

    /** 还原合并文本中的直接补充部分（去掉 {@code 对话补充：} 行起的尾段）。 */
    static String directText(String stored) {
        if (stored == null) {
            return null;
        }
        if (stored.startsWith(DIALOGUE_LINE)) {
            return null;
        }
        int index = stored.indexOf(DIALOGUE_SEPARATOR);
        return index < 0 ? stored : stored.substring(0, index);
    }

    /** 规划提案裁定备注：立即投递的作者消息，写入时间线（与裁定同事务）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void writeDeliveredAuthorMessage(long runId, String content, Long authorId) {
        if (content == null || content.isBlank()) {
            return;
        }
        messages.insert(new NewMessage(runId, UUID.randomUUID().toString(), AUTHOR, content, null, authorId, true));
    }

    /** 类别顺序 */
    private static int kindOrder(String kind) {
        return switch (kind) {
            case MESSAGE -> 0;
            case AUTHOR_REQUEST -> 1;
            case PLAN_PROPOSAL -> 2;
            default -> 3;
        };
    }

    /** 视图 */
    static BookCreationDialogueMessageVo view(DialogueMessageMapper.Row row) {
        return new BookCreationDialogueMessageVo(row.id(), row.messageId(), row.runId(), row.sender(),
                row.content(), row.deliveredAt(), row.createdAt());
    }

    /** 无效 */
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }

    /** 缺失 */
    private static BusinessException missing(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND_ERROR, message);
    }
}
