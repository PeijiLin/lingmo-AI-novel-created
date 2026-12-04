package com.linpj.novel.create.bookcreation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.exception.ThrowsUtils;
import com.linpj.novel.create.mapper.novel.BookPlanMapper;
import com.linpj.novel.create.mapper.novel.BookModelCallMapper;
import com.linpj.novel.create.mapper.novel.CreateBookMapper;
import com.linpj.novel.create.pojo.dto.AiChatRequest;
import com.linpj.novel.create.pojo.dto.BookPlanRequest.Intent;
import com.linpj.novel.create.pojo.entity.CreateBook;
import com.linpj.novel.create.pojo.entity.NovelWikiPage;
import com.linpj.novel.create.pojo.pipeline.BookContinuationBaseline;
import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent.ChapterCard;
import com.linpj.novel.create.pojo.pipeline.BookPlanningContext;
import com.linpj.novel.create.pojo.pipeline.CreationMode;
import com.linpj.novel.create.pojo.pipeline.CreationTaskKind;
import com.linpj.novel.create.pojo.vo.BookPlanVo;
import com.linpj.novel.create.security.InputGuard;
import com.linpj.novel.create.security.SafetyAuditService;
import com.linpj.novel.create.service.wiki.WikiPageService;
import com.linpj.novel.create.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlanService {
    private static final Type CARD_LIST = new TypeToken<List<ChapterCard>>() {}.getType();
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_PLANNING;

    private final BookPlanMapper plans;
    private final CreateBookMapper drafts;
    private final WikiPageService wiki;
    private final BookCreationExecution executions;
    private final InputGuard inputGuard;
    private final SafetyAuditService audit;
    private final BookModelCallMapper usage;

    public BookPlanService(BookPlanMapper plans, CreateBookMapper drafts, WikiPageService wiki,
                           BookCreationExecution executions, InputGuard inputGuard, SafetyAuditService audit,
                           BookModelCallMapper usage) {
        this.plans = plans;
        this.drafts = drafts;
        this.wiki = wiki;
        this.executions = executions;
        this.inputGuard = inputGuard;
        this.audit = audit;
        this.usage = usage;
    }

    public Intent validateIntent(long bookId, Intent input) {
        Intent intent = BookPlanValidator.normalize(input);
        AiChatRequest guardRequest = new AiChatRequest();
        guardRequest.setBookId(bookId);
        guardRequest.setUserInput(JsonUtil.toJson(intent));
        int average = (int) (((long) intent.targetTotalWords() + intent.chapterCount() - 1) / intent.chapterCount());
        guardRequest.setTargetWordCount(intent.targetChapterWords() == null ? average
                : Math.max(average, intent.targetChapterWords()));
        var verdict = inputGuard.precheck(guardRequest);
        if (verdict.blocked() || verdict.flagged()) {
            audit.record(bookId, "PRE", verdict.category(), verdict.blocked() ? "REJECT" : "FLAG", verdict.reason());
        }
        ThrowsUtils.throwIf(verdict.blocked(), ErrorCode.PARAMS_ERROR, verdict.reason() + "。" + verdict.suggestion());
        return intent;
    }

    @Transactional
    public BookPlanVo create(long bookId, Long sourcePlanId, Intent intent) {
        ThrowsUtils.throwIf(plans.lockBook(bookId) == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        if (sourcePlanId != null) {
            ThrowsUtils.throwIf(!"CONFIRMED".equals(get(bookId, sourcePlanId).status()),
                    ErrorCode.CONFLICT_ERROR, "只能从已确认的规划派生");
        }
        var continuation = readContinuation(bookId, intent.chapterCount(), false);
        var wikiIds = wiki.listCanonPages(bookId).stream().map(NovelWikiPage::getId).toList();
        String canon = wikiIds.isEmpty() ? null : wiki.renderPages(bookId, wikiIds);
        var context = new BookPlanningContext(continuation.baseline().startOrdinal(), continuation.recentText(), canon);
        long planId = plans.insert(bookId, sourcePlanId, JsonUtil.toJson(intent),
                JsonUtil.toJson(continuation.baseline()));
        executions.enqueue(planId, null, KIND, CreationMode.STANDARD, "book-plan:" + planId, context);
        return get(bookId, planId);
    }

    public BookPlanVo get(long bookId, long planId) {
        var plan = requirePlan(plans.find(bookId, planId));
        var wait = "GENERATING".equals(plan.status()) || "FAILED".equals(plan.status())
                ? usage.planningWait(bookId, planId) : null;
        return toView(plan, wait);
    }

    @Transactional
    public BookPlanVo edit(long bookId, long planId, Long expectedVersion, BookPlanContent content) {
        var current = editable(bookId, planId, expectedVersion);
        Set<UUID> originalKeys = chapterKeys(current.content());
        var prepared = prepareCards(content, originalKeys, false);
        persistDraft(current, prepared);
        return get(bookId, planId);
    }

    @Transactional
    public BookPlanVo confirm(long bookId, long planId, Long expectedVersion) {
        ThrowsUtils.throwIf(plans.lockBook(bookId) == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        var current = editable(bookId, planId, expectedVersion);
        requireValid(current.validationIssues());
        var actual = readContinuation(bookId, current.intent().chapterCount(), true).baseline();
        ThrowsUtils.throwIf(!current.continuation().prefix().equals(actual.prefix()),
                ErrorCode.CONFLICT_ERROR, "续写前文已变化，请基于最新正文重新规划");
        for (var placeholder : actual.placeholders()) {
            if (plans.bindPlaceholder(planId, placeholder.ordinal(), placeholder.draftId(),
                    placeholder.contentRevision()) != 1) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "空占位章无法绑定到当前规划");
            }
        }
        if (plans.confirm(planId, current.version(), JsonUtil.toJson(actual)) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划状态已变更");
        }
        return get(bookId, planId);
    }

    @Transactional
    public void finishGeneration(BookExecutionClaim task, BookPlanContent content) {
        var current = toView(requirePlan(plans.lock(task.bookId(), task.planId())));
        if (!"GENERATING".equals(current.status())) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划当前不可写入生成稿");
        }
        Set<UUID> sourceKeys = current.sourcePlanId() == null ? Set.of()
                : chapterKeys(get(current.bookId(), current.sourcePlanId()).content());
        ThrowsUtils.throwIf(content == null || content.chapters() == null || content.chapters().isEmpty(),
                ErrorCode.PARAMS_ERROR, "规划模型未返回章节卡，请重新发起规划");
        var generated = prepareCards(content, sourceKeys, true);
        executions.complete(task.taskId(), KIND, task.generation(), generated);
        persistDraft(current, generated);
    }

    @Transactional
    public void failGeneration(BookExecutionClaim task, String reason) {
        failGeneration(task, reason, null);
    }

    @Transactional
    public void failGeneration(BookExecutionClaim task, String reason, BookModelFailure.Kind failure) {
        // 与成功回写路径按相同顺序加锁。
        var plan = plans.lock(task.bookId(), task.planId());
        if (plan != null && "GENERATING".equals(plan.status()) && (failure == null
                ? executions.fail(task.taskId(), KIND, task.generation(), reason)
                : executions.fail(task.taskId(), KIND, task.generation(), reason, failure.name()))) {
            if (plans.fail(plan.id(), reason) != 1) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划状态已变更");
            }
        }
    }

    private BookPlanVo editable(long bookId, long planId, Long expectedVersion) {
        var current = toView(requirePlan(plans.lock(bookId, planId)));
        ThrowsUtils.throwIf(!"DRAFT".equals(current.status()) || !Objects.equals(expectedVersion, current.version()),
                ErrorCode.CONFLICT_ERROR, "规划不可编辑或版本已变更，请重新加载");
        return current;
    }

    private void persistDraft(BookPlanVo current, BookPlanContent content) {
        String outline = JsonUtil.toJson(content.withChapters(null));
        if (plans.saveDraft(current.id(), current.version(), current.status(), outline) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划版本已变更");
        }
        plans.clearCards(current.id());
        for (int i = 0; i < content.chapters().size(); i++) {
            ChapterCard card = content.chapters().get(i);
            int ordinal = current.continuation().startOrdinal() + i;
            if (plans.insertCard(current.id(), card.chapterKey().toString(), ordinal,
                    card.targetWords(), JsonUtil.toJson(card)) != 1) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "保存章卡失败");
            }
        }
    }

    private BookContinuation.Inspection readContinuation(long bookId, int plannedCount, boolean lockDrafts) {
        var query = new LambdaQueryWrapper<CreateBook>().eq(CreateBook::getBookId, bookId)
                .orderByAsc(CreateBook::getNumber);
        if (lockDrafts) {
            query.last("FOR UPDATE");
        }
        return BookContinuation.inspect(drafts.selectList(query), plannedCount);
    }

    private static BookPlanContent prepareCards(BookPlanContent content, Set<UUID> allowedKeys, boolean generated) {
        ThrowsUtils.throwIf(content == null, ErrorCode.PARAMS_ERROR, "规划正文不能为空");
        Set<UUID> usedKeys = new HashSet<>();
        List<ChapterCard> result = new ArrayList<>();
        for (ChapterCard card : content.chapters() == null ? List.<ChapterCard>of() : content.chapters()) {
            ThrowsUtils.throwIf(card == null || !BookPlanValidator.positive(card.targetWords()),
                    ErrorCode.PARAMS_ERROR, "每张章卡都需要正数目标字数");
            UUID key = card.chapterKey();
            if (key != null && (!allowedKeys.contains(key) || usedKeys.contains(key))) {
                ThrowsUtils.throwIf(!generated, ErrorCode.PARAMS_ERROR, "章卡标识无效或重复");
                key = null;
            }
            ChapterCard prepared = key == null ? card.withKey(UUID.randomUUID()) : card;
            usedKeys.add(prepared.chapterKey());
            result.add(prepared);
        }
        return content.withChapters(List.copyOf(result));
    }

    private static Set<UUID> chapterKeys(BookPlanContent content) {
        return content == null ? Set.of()
                : content.chapters().stream().map(ChapterCard::chapterKey).collect(Collectors.toSet());
    }

    private static void requireValid(List<String> issues) {
        ThrowsUtils.throwIf(!issues.isEmpty(), ErrorCode.PARAMS_ERROR, String.join("。", issues));
    }

    private static BookPlanRow requirePlan(BookPlanRow plan) {
        ThrowsUtils.throwIf(plan == null, ErrorCode.NOT_FOUND_ERROR, "规划不存在");
        return plan;
    }

    private static BookPlanVo toView(BookPlanRow row) {
        return toView(row, null);
    }

    private static BookPlanVo toView(BookPlanRow row, BookModelCallMapper.TaskWait wait) {
        Intent intent = JsonUtil.fromJson(row.intent(), Intent.class);
        BookPlanContent outline = JsonUtil.fromJson(row.outline(), BookPlanContent.class);
        BookPlanContent content = outline == null ? null : outline.withChapters(JsonUtil.fromJson(row.cards(), CARD_LIST));
        BookContinuationBaseline continuation = row.continuation() == null ? BookContinuationBaseline.empty()
                : JsonUtil.fromJson(row.continuation(), BookContinuationBaseline.class);
        return new BookPlanVo(row.id(), row.bookId(), row.revision(), row.version(), row.sourcePlanId(), row.status(),
                intent, content, BookPlanValidator.issues(intent, content), row.failure(), continuation,
                wait == null ? null : wait.failureCode(), wait == null ? null : wait.reason(),
                wait == null ? null : wait.retryAt());
    }
}
