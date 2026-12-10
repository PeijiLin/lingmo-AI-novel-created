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
import com.linpj.novel.create.pojo.pipeline.VolumePlanContent;
import com.linpj.novel.create.pojo.pipeline.VolumePlanningContext;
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
        var prepared = prepareCards(mergeMissingFields(content, current.content()), originalKeys, false);
        persistDraft(current, prepared);
        return get(bookId, planId);
    }

    /**
     * 部分更新合并：请求未携带的字段（null）保留现值，避免只改主线时把章节卡/弧光整表清空
     * （实测事故：仅传 mainPlot 的编辑会把 chapters 清空并导致确认失败）。
     * volumes 在记录构造时已把 null 归一为空列表，故以「空列表 + 现值非空」视为未携带。
     * 需要真正清空某字段时传空字符串（mainPlot/endingDirection）或显式空列表（characterArcs）。
     */
    private static BookPlanContent mergeMissingFields(BookPlanContent incoming, BookPlanContent current) {
        if (incoming == null || current == null) {
            return incoming;
        }
        return new BookPlanContent(
                incoming.mainPlot() != null ? incoming.mainPlot() : current.mainPlot(),
                incoming.characterArcs() != null ? incoming.characterArcs() : current.characterArcs(),
                incoming.endingDirection() != null ? incoming.endingDirection() : current.endingDirection(),
                incoming.volumes() != null && !incoming.volumes().isEmpty()
                        ? incoming.volumes() : current.volumes(),
                incoming.chapters() != null ? incoming.chapters() : current.chapters());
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

    /**
     * L1 卷细化：从当前规划派生一个 GENERATING 修订并登记卷细化任务；只允许细化包含下一待写章的当前卷。
     * 后续卷保留概要，细化结果由 worker 写回该修订后转 DRAFT 供作者确认。
     */
    @Transactional
    public BookPlanVo refineVolume(long bookId, long planId, UUID volumeKey) {
        ThrowsUtils.throwIf(plans.lockBook(bookId) == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        BookPlanVo current = toView(requirePlan(plans.lock(bookId, planId)));
        ThrowsUtils.throwIf(!List.of("DRAFT", "CONFIRMED").contains(current.status()),
                ErrorCode.CONFLICT_ERROR, "当前规划不可细化");
        var volume = current.content() == null ? null : current.content().volumes().stream()
                .filter(item -> volumeKey != null && volumeKey.equals(item.volumeKey())).findFirst().orElse(null);
        ThrowsUtils.throwIf(volume == null || volume.startOrdinal() == null || volume.endOrdinal() == null,
                ErrorCode.NOT_FOUND_ERROR, "分卷不存在");
        int next = current.continuation().startOrdinal();
        ThrowsUtils.throwIf(next < volume.startOrdinal() || next > volume.endOrdinal(),
                ErrorCode.CONFLICT_ERROR, "只能细化当前卷（包含下一待写章）");
        long derived = deriveVolumeDraft(bookId, current);
        executions.enqueue(derived, null, CreationTaskKind.BOOK_VOLUME_PLANNING, CreationMode.STANDARD,
                "book-volume:" + derived + ":" + volumeKey, new VolumePlanningContext(volumeKey.toString()));
        return get(bookId, derived);
    }

    private long deriveVolumeDraft(long bookId, BookPlanVo source) {
        long derived = plans.insert(bookId, source.id(), JsonUtil.toJson(source.intent()),
                JsonUtil.toJson(source.continuation()));
        plans.copyCards(source.id(), derived);
        plans.copyVolumes(source.id(), derived);
        plans.copyOutline(source.id(), derived);
        return derived;
    }

    /** L1 卷细化完成：替换本卷章卡（稳定章键）、更新卷概要、规划转 DRAFT 等作者确认。 */
    @Transactional
    public void finishVolumeRefinement(BookExecutionClaim task, String volumeKey, VolumePlanContent content) {
        var plan = plans.lock(task.bookId(), task.planId());
        ThrowsUtils.throwIf(plan == null || !"GENERATING".equals(plan.status()), ErrorCode.CONFLICT_ERROR,
                "规划当前不可写入细化稿");
        ThrowsUtils.throwIf(content == null || content.chapters().isEmpty(), ErrorCode.PARAMS_ERROR,
                "卷细化模型未返回章卡");
        var volume = plans.listVolumes(task.planId()).stream()
                .filter(item -> volumeKey.equals(item.volumeKey())).findFirst().orElse(null);
        ThrowsUtils.throwIf(volume == null, ErrorCode.NOT_FOUND_ERROR, "分卷不存在");
        int count = volume.endOrdinal() - volume.startOrdinal() + 1;
        ThrowsUtils.throwIf(content.chapters().size() != count, ErrorCode.PARAMS_ERROR,
                "卷细化章数必须等于本卷章数（" + count + "）");
        var slots = plans.cardSlots(task.planId(), volume.startOrdinal(), volume.endOrdinal()).stream()
                .collect(Collectors.toMap(BookPlanMapper.CardSlot::ordinal, BookPlanMapper.CardSlot::chapterKey));
        plans.deleteCardsRange(task.planId(), volume.startOrdinal(), volume.endOrdinal());
        for (int i = 0; i < count; i++) {
            int ordinal = volume.startOrdinal() + i;
            ChapterCard card = content.chapters().get(i);
            ThrowsUtils.throwIf(card == null || card.title() == null || card.title().isBlank()
                            || card.targetWords() == null || card.targetWords() <= 0,
                    ErrorCode.PARAMS_ERROR, "第 " + ordinal + " 章细化章卡不完整");
            String key = slots.getOrDefault(ordinal, UUID.randomUUID().toString());
            ChapterCard prepared = sanitizeQuality(card.withKey(UUID.fromString(key)));
            ThrowsUtils.throwIf(plans.insertCardInVolume(task.planId(), key, ordinal, prepared.targetWords(),
                    JsonUtil.toJson(prepared), volume.volumeKey()) != 1,
                    ErrorCode.SYSTEM_ERROR, "细化章卡保存失败");
        }
        ThrowsUtils.throwIf(plans.updateVolume(task.planId(), volumeKey, content.goal(), content.mainConflict(),
                        content.turn(), content.endChange(), content.nextCondition(), JsonUtil.toJson(content),
                        "REFINED") != 1,
                ErrorCode.CONFLICT_ERROR, "分卷状态已变化");
        ThrowsUtils.throwIf(plans.saveDraft(task.planId(), plan.version(), "GENERATING", plan.outline()) != 1,
                ErrorCode.CONFLICT_ERROR, "规划版本已变化");
        executions.complete(task.taskId(), CreationTaskKind.BOOK_VOLUME_PLANNING, task.generation(), content);
    }

    @Transactional
    public void failVolumeRefinement(BookExecutionClaim task, String reason) {
        var plan = plans.lock(task.bookId(), task.planId());
        if (plan != null && "GENERATING".equals(plan.status())
                && executions.fail(task.taskId(), CreationTaskKind.BOOK_VOLUME_PLANNING, task.generation(), reason)) {
            plans.fail(plan.id(), reason);
        }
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
        var volumes = persistVolumes(current.id(), current.intent(), current.continuation().startOrdinal());
        for (int i = 0; i < content.chapters().size(); i++) {
            ChapterCard card = content.chapters().get(i);
            int ordinal = current.continuation().startOrdinal() + i;
            String volumeKey = volumes.stream()
                    .filter(volume -> ordinal >= volume.startOrdinal() && ordinal <= volume.endOrdinal())
                    .map(BookPlanMapper.Volume::volumeKey)
                    .findFirst().orElse(null);
            if (plans.insertCardInVolume(current.id(), card.chapterKey().toString(), ordinal,
                    card.targetWords(), JsonUtil.toJson(card), volumeKey) != 1) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "保存章卡失败");
            }
        }
    }

    /**
     * 按意图的分卷章数重建卷行：卷键按卷序保留（稳定），区间从续写起点连续展开。
     * 已有卷的概要/状态字段在重建时保留，供后续卷细化写入。
     */
    private List<BookPlanMapper.Volume> persistVolumes(long planId, Intent intent, int startOrdinal) {
        var previous = plans.listVolumes(planId).stream()
                .collect(Collectors.toMap(BookPlanMapper.Volume::volumeNo, volume -> volume));
        plans.clearVolumes(planId);
        List<Integer> counts = intent.volumeChapterCounts() == null || intent.volumeChapterCounts().isEmpty()
                ? List.of(intent.chapterCount()) : intent.volumeChapterCounts();
        int ordinal = startOrdinal;
        for (int i = 0; i < counts.size(); i++) {
            var prior = previous.get(i + 1);
            int end = ordinal + counts.get(i) - 1;
            plans.insertVolume(planId,
                    prior == null ? UUID.randomUUID().toString() : prior.volumeKey(),
                    i + 1, ordinal, end, prior == null ? null : prior.targetWords(),
                    prior == null ? null : prior.goal(), prior == null ? null : prior.mainConflict(),
                    prior == null ? null : prior.turn(), prior == null ? null : prior.endChange(),
                    prior == null ? null : prior.nextCondition(), prior == null ? null : prior.summary(),
                    prior == null ? "SUMMARY" : prior.status());
            ordinal = end + 1;
        }
        return plans.listVolumes(planId);
    }

    private BookContinuation.Inspection readContinuation(long bookId, int plannedCount, boolean lockDrafts) {
        var query = new LambdaQueryWrapper<CreateBook>().eq(CreateBook::getBookId, bookId)
                .orderByAsc(CreateBook::getNumber);
        if (lockDrafts) {
            query.last("FOR UPDATE");
        }
        return BookContinuation.inspect(drafts.selectList(query), plannedCount);
    }

    /** L6：模型生成章卡的质量档只保留 REFINED/PRECISE，其余（FAST/STANDARD/非法值）剥离为跟随任务档。 */
    static ChapterCard sanitizeQuality(ChapterCard card) {
        var quality = card.qualityMode();
        return quality == CreationMode.REFINED || quality == CreationMode.PRECISE ? card : card.withQuality(null);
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
            ChapterCard prepared = sanitizeQuality(key == null ? card.withKey(UUID.randomUUID()) : card);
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

    private BookPlanVo toView(BookPlanRow row) {
        return toView(row, null);
    }

    private BookPlanVo toView(BookPlanRow row, BookModelCallMapper.TaskWait wait) {
        Intent intent = JsonUtil.fromJson(row.intent(), Intent.class);
        BookPlanContent outline = JsonUtil.fromJson(row.outline(), BookPlanContent.class);
        var volumes = plans.listVolumes(row.id()).stream().map(BookPlanService::volumeSummary).toList();
        BookPlanContent content = outline == null ? null
                : outline.withChapters(JsonUtil.fromJson(row.cards(), CARD_LIST)).withVolumes(volumes);
        BookContinuationBaseline continuation = row.continuation() == null ? BookContinuationBaseline.empty()
                : JsonUtil.fromJson(row.continuation(), BookContinuationBaseline.class);
        return new BookPlanVo(row.id(), row.bookId(), row.revision(), row.version(), row.sourcePlanId(), row.status(),
                intent, content, BookPlanValidator.issues(intent, content), row.failure(), continuation,
                wait == null ? null : wait.failureCode(), wait == null ? null : wait.reason(),
                wait == null ? null : wait.retryAt());
    }

    private static BookPlanContent.VolumeSummary volumeSummary(BookPlanMapper.Volume volume) {
        return new BookPlanContent.VolumeSummary(
                volume.volumeKey() == null ? null : UUID.fromString(volume.volumeKey()),
                volume.volumeNo(), volume.startOrdinal(), volume.endOrdinal(), volume.goal(),
                volume.mainConflict(), volume.turn(), volume.endChange(), volume.nextCondition(),
                volume.status());
    }
}
