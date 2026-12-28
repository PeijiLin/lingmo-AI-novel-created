package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanExtensionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanningContext;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumePlanContent;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumePlanningContext;
import com.linpj.novel.create.module.creation.pojo.BookPlanVo;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.JsonUtil;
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
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuation;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;

/** 书籍计划服务 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookPlanService {
    /** CARDLIST列表 */
    private static final Type CARD_LIST = new TypeToken<List<ChapterCard>>() {}.getType();
    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_PLANNING;
    /** DEF-17：GENERATING 超过该时长视为卡死（正常规划 1-3 分钟；Kafka 消费挂起可持朝 1 小时） */
    private static final long GENERATING_STALLED_AFTER_MS = java.time.Duration.ofMinutes(15).toMillis();

    /** 计划 */
    private final BookPlanMapper plans;
    /** 草稿 */
    private final CreateBookMapper drafts;
    /** Wiki */
    private final WikiPageService wiki;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 输入守卫 */
    private final InputGuard inputGuard;
    /** 审计 */
    private final SafetyAuditService audit;
    /** 使用量 */
    private final BookModelCallMapper usage;
    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;

    public BookPlanService(BookPlanMapper plans, CreateBookMapper drafts, WikiPageService wiki,
                           BookCreationExecution executions, InputGuard inputGuard, SafetyAuditService audit,
                           BookModelCallMapper usage, BookCreationRunMapper runs) {
        this.plans = plans;
        this.drafts = drafts;
        this.wiki = wiki;
        this.executions = executions;
        this.inputGuard = inputGuard;
        this.audit = audit;
        this.usage = usage;
        this.runs = runs;
    }

    /** 校验Intent */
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

    /** 创建 */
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

    /** 获取 */
    public BookPlanVo get(long bookId, long planId) {
        var plan = requirePlan(plans.find(bookId, planId));
        var wait = "GENERATING".equals(plan.status()) || "FAILED".equals(plan.status())
                ? usage.planningWait(bookId, planId) : null;
        return toView(plan, wait);
    }

    /** 规划历史（服务端恢复：不依赖 localStorage）。 */
    public List<BookPlanMapper.Summary> list(long bookId, int limit) {
        ThrowsUtils.throwIf(limit < 1 || limit > 50, ErrorCode.PARAMS_ERROR, "规划列表数量必须在 1 到 50 之间");
        return plans.list(bookId, limit);
    }

    /**
     * 扩展规划：从确认版派生新规划，保留旧章卡（稳定键），只生成新增章段。
     * 以当前正文基线为起点，避免扩展草稿期间采用章节导致确认失败。
     */
    @Transactional
    public BookPlanVo extend(long bookId, long planId, com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Extend request) {
        ThrowsUtils.throwIf(request == null || request.additionalChapters() == null
                        || request.additionalChapters() < 1 || request.additionalChapters() > 30
                        || request.targetChapterWords() == null || request.targetChapterWords() <= 0,
                ErrorCode.PARAMS_ERROR, "扩展章数须为 1–30，每章字数须为正数");
        ThrowsUtils.throwIf(plans.lockBook(bookId) == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        var source = toView(requirePlan(plans.lock(bookId, planId)));
        ThrowsUtils.throwIf(!"CONFIRMED".equals(source.status()), ErrorCode.CONFLICT_ERROR,
                "只能从已确认规划扩展");
        ThrowsUtils.throwIf(request.expectedVersion() != null && request.expectedVersion() != source.version(),
                ErrorCode.CONFLICT_ERROR, "规划版本已变化，请刷新后重试");
        ThrowsUtils.throwIf(runs.hasExtensionBlockingRun(bookId), ErrorCode.CONFLICT_ERROR,
                "请先结束/采用当前整书任务后再扩展规划，避免续写基线变化");

        int sourceStart = source.continuation().startOrdinal();
        int sourceEnd = sourceStart + source.intent().chapterCount() - 1;
        int additional = request.additionalChapters();
        var baseline = readContinuation(bookId, source.intent().chapterCount() + additional, false).baseline();
        int curStart = baseline.startOrdinal();
        int retainFrom = curStart;
        int retainTo = Math.max(sourceEnd, curStart - 1);
        int appendFrom = Math.max(curStart, sourceEnd + 1);
        int appendTo = retainTo + additional;
        int chapterCount = appendTo - curStart + 1;
        int targetNewWords = additional * request.targetChapterWords();
        int retainedWords = retainedWords(source, retainFrom, Math.min(retainTo, sourceEnd));
        List<Integer> volumeCounts = volumeCountsForExtension(source, retainFrom, sourceEnd, appendFrom, appendTo,
                chapterCount);
        Intent intent = new Intent(source.intent().synopsis(), retainedWords + targetNewWords, chapterCount,
                request.targetChapterWords(), source.intent().pov(), source.intent().style(),
                source.intent().mainCharacters(), source.intent().lockedConstraints(), volumeCounts);

        long derived = plans.insert(bookId, source.id(), JsonUtil.toJson(intent), JsonUtil.toJson(baseline));
        plans.copyCards(source.id(), derived);
        if (retainFrom > sourceStart) {
            plans.deleteCardsRange(derived, 0, retainFrom - 1);
        }
        plans.copyOutline(source.id(), derived);
        plans.copyVolumes(source.id(), derived);
        persistVolumes(derived, intent, curStart);
        var context = new BookPlanExtensionContext(source.id(), retainFrom, Math.min(retainTo, sourceEnd),
                appendFrom, appendTo, request.targetChapterWords(), targetNewWords);
        executions.enqueue(derived, null, CreationTaskKind.BOOK_PLAN_EXTENSION, CreationMode.STANDARD,
                "book-plan-extend:" + derived, context);
        return get(bookId, derived);
    }

    /** 扩展完成：追加新增章卡，保留旧章卡与章键，规划转 DRAFT 供作者确认。 */
    @Transactional
    public void finishExtension(BookExecutionClaim task, BookPlanContent content, BookPlanExtensionContext context) {
        var current = toView(requirePlan(plans.lock(task.bookId(), task.planId())));
        ThrowsUtils.throwIf(!"GENERATING".equals(current.status()), ErrorCode.CONFLICT_ERROR,
                "规划当前不可写入扩展稿");
        int count = context.appendTo() - context.appendFrom() + 1;
        ThrowsUtils.throwIf(content == null || content.chapters() == null || content.chapters().size() != count,
                ErrorCode.PARAMS_ERROR, "扩展模型未返回 " + count + " 张新增章卡");
        var prepared = prepareCards(content, Set.of(), true);
        int words = prepared.chapters().stream().mapToInt(ChapterCard::targetWords).sum();
        ThrowsUtils.throwIf(words != context.targetNewWords(), ErrorCode.PARAMS_ERROR,
                "新增章卡目标字数合计应为 " + context.targetNewWords() + "，实际 " + words);
        var volumes = plans.listVolumes(task.planId());
        for (int i = 0; i < count; i++) {
            int ordinal = context.appendFrom() + i;
            ChapterCard card = prepared.chapters().get(i);
            String volumeKey = volumes.stream()
                    .filter(volume -> ordinal >= volume.startOrdinal() && ordinal <= volume.endOrdinal())
                    .map(BookPlanMapper.Volume::volumeKey)
                    .findFirst().orElse(null);
            if (plans.insertCardInVolume(task.planId(), card.chapterKey().toString(), ordinal,
                    card.targetWords(), JsonUtil.toJson(card), volumeKey) != 1) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "扩展章卡保存失败");
            }
        }
        var base = current.content();
        var outline = new BookPlanContent(
                content.mainPlot() != null && !content.mainPlot().isBlank() ? content.mainPlot() : base.mainPlot(),
                content.characterArcs() != null && !content.characterArcs().isEmpty()
                        ? content.characterArcs() : base.characterArcs(),
                content.endingDirection() != null && !content.endingDirection().isBlank()
                        ? content.endingDirection() : base.endingDirection(),
                base.volumes(), List.of());
        if (plans.saveDraft(task.planId(), current.version(), "GENERATING", JsonUtil.toJson(outline)) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划版本已变化");
        }
        executions.complete(task.taskId(), CreationTaskKind.BOOK_PLAN_EXTENSION, task.generation(), prepared);
    }

    /** 失败扩展 */
    @Transactional
    public void failExtension(BookExecutionClaim task, String reason) {
        failExtension(task, reason, null);
    }

    /** 失败扩展 */
    @Transactional
    public void failExtension(BookExecutionClaim task, String reason, BookModelFailure.Kind failure) {
        var plan = plans.lock(task.bookId(), task.planId());
        if (plan != null && "GENERATING".equals(plan.status()) && (failure == null
                ? executions.fail(task.taskId(), CreationTaskKind.BOOK_PLAN_EXTENSION, task.generation(), reason)
                : executions.fail(task.taskId(), CreationTaskKind.BOOK_PLAN_EXTENSION, task.generation(), reason,
                        failure.name()))) {
            if (plans.fail(plan.id(), reason) != 1) {
                throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划状态已变更");
            }
        }
    }

    /** retained词语 */
    private static int retainedWords(BookPlanVo source, int from, int to) {
        if (from > to || source.content() == null || source.content().chapters() == null) {
            return 0;
        }
        int start = source.continuation().startOrdinal();
        int words = 0;
        for (int ordinal = from; ordinal <= to; ordinal++) {
            int index = ordinal - start;
            if (index >= 0 && index < source.content().chapters().size()) {
                Integer value = source.content().chapters().get(index).targetWords();
                if (value != null) {
                    words += value;
                }
            }
        }
        return words;
    }

    /** 卷数量扩展 */
    private static List<Integer> volumeCountsForExtension(BookPlanVo source, int retainFrom, int sourceEnd,
                                                          int appendFrom, int appendTo, int chapterCount) {
        List<Integer> counts = new ArrayList<>();
        if (retainFrom <= sourceEnd && source.content() != null && source.content().volumes() != null) {
            for (var volume : source.content().volumes()) {
                if (volume.startOrdinal() == null || volume.endOrdinal() == null
                        || volume.endOrdinal() < retainFrom || volume.startOrdinal() > sourceEnd) {
                    continue;
                }
                int from = Math.max(volume.startOrdinal(), retainFrom);
                int to = Math.min(volume.endOrdinal(), sourceEnd);
                if (to >= from) {
                    counts.add(to - from + 1);
                }
            }
            int retained = counts.stream().mapToInt(Integer::intValue).sum();
            if (retained != sourceEnd - retainFrom + 1) {
                counts.clear();
                counts.add(sourceEnd - retainFrom + 1);
            }
        }
        int remaining = appendTo - appendFrom + 1;
        while (remaining > 0) {
            int chunk = Math.min(30, remaining);
            counts.add(chunk);
            remaining -= chunk;
        }
        if (counts.isEmpty()) {
            counts.add(chapterCount);
        }
        return List.copyOf(counts);
    }

    /** edit */
    @Transactional
    public BookPlanVo edit(long bookId, long planId, Long expectedVersion, BookPlanContent content) {
        var current = editable(bookId, planId, expectedVersion);
        Set<UUID> originalKeys = chapterKeys(current.content());
        var prepared = prepareCards(mergeMissingFields(content, current.content()), originalKeys, false);
        Intent adjusted = intentForCards(current.intent(), prepared);
        boolean intentChanged = adjusted.chapterCount() != current.intent().chapterCount()
                || !Objects.equals(adjusted.targetTotalWords(), current.intent().targetTotalWords());
        if (intentChanged
                && plans.updateIntent(current.id(), current.version(), JsonUtil.toJson(adjusted)) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划版本已变更");
        }
        persistDraft(current, prepared, adjusted);
        return get(bookId, planId);
    }

    /** DRAFT 编辑章节卡后保持意图与内容一致：章数、总字数、分卷章数随卡片调整。 */
    private static Intent intentForCards(Intent base, BookPlanContent content) {
        int count = Math.max(1, content.chapters().size());
        int words = content.chapters().stream()
                .filter(card -> card.targetWords() != null && card.targetWords() > 0)
                .mapToInt(ChapterCard::targetWords).sum();
        List<Integer> counts = base.volumeChapterCounts();
        int sum = counts == null ? 0 : counts.stream().mapToInt(Integer::intValue).sum();
        if (counts == null || counts.isEmpty() || sum != count) {
            counts = List.of(count);
        }
        return new Intent(base.synopsis(), Math.max(words, 1), count, base.targetChapterWords(), base.pov(),
                base.style(), base.mainCharacters(), base.lockedConstraints(), counts);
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

    /** 确认 */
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
        // 细化派生会复制当前规划的 continuation；来源规划确认后已有正文落库时旧基线失效，
        // 派生草稿将永远无法通过 confirm 的基线校验（「续写前文已变化」），故在此提前拒绝。
        var actualBaseline = readContinuation(bookId, current.intent().chapterCount(), false).baseline();
        ThrowsUtils.throwIf(!current.continuation().prefix().equals(actualBaseline.prefix()),
                ErrorCode.CONFLICT_ERROR, "续写前文已变化，请基于最新正文重新规划");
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

    /** derive卷草稿 */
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

    /** 失败卷Refinement */
    @Transactional
    public void failVolumeRefinement(BookExecutionClaim task, String reason) {
        var plan = plans.lock(task.bookId(), task.planId());
        if (plan != null && "GENERATING".equals(plan.status())
                && executions.fail(task.taskId(), CreationTaskKind.BOOK_VOLUME_PLANNING, task.generation(), reason)) {
            plans.fail(plan.id(), reason);
        }
    }

    /** 完成生成 */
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

    /** 失败生成 */
    @Transactional
    public void failGeneration(BookExecutionClaim task, String reason) {
        failGeneration(task, reason, null);
    }

    /** 失败生成 */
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

    /** editable */
    private BookPlanVo editable(long bookId, long planId, Long expectedVersion) {
        var current = toView(requirePlan(plans.lock(bookId, planId)));
        ThrowsUtils.throwIf(!"DRAFT".equals(current.status()) || !Objects.equals(expectedVersion, current.version()),
                ErrorCode.CONFLICT_ERROR, "规划不可编辑或版本已变更，请重新加载");
        return current;
    }

    /** 持久化草稿 */
    private void persistDraft(BookPlanVo current, BookPlanContent content) {
        persistDraft(current, content, current.intent());
    }

    /** 持久化草稿 */
    private void persistDraft(BookPlanVo current, BookPlanContent content, Intent intent) {
        String outline = JsonUtil.toJson(content.withChapters(null));
        if (plans.saveDraft(current.id(), current.version(), current.status(), outline) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "规划版本已变更");
        }
        plans.clearCards(current.id());
        var volumes = persistVolumes(current.id(), intent, current.continuation().startOrdinal());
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

    /** 读取续写 */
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

    /** prepare卡片 */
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

    /** 章节键 */
    private static Set<UUID> chapterKeys(BookPlanContent content) {
        return content == null ? Set.of()
                : content.chapters().stream().map(ChapterCard::chapterKey).collect(Collectors.toSet());
    }

    /** 确保有效 */
    private static void requireValid(List<String> issues) {
        ThrowsUtils.throwIf(!issues.isEmpty(), ErrorCode.PARAMS_ERROR, String.join("。", issues));
    }

    /** 确保计划 */
    private static BookPlanRow requirePlan(BookPlanRow plan) {
        ThrowsUtils.throwIf(plan == null, ErrorCode.NOT_FOUND_ERROR, "规划不存在");
        return plan;
    }

    /** 转换为视图 */
    private BookPlanVo toView(BookPlanRow row) {
        return toView(row, null);
    }

    /** 转换为视图 */
    private BookPlanVo toView(BookPlanRow row, BookModelCallMapper.TaskWait wait) {
        Intent intent = JsonUtil.fromJson(row.intent(), Intent.class);
        BookPlanContent outline = JsonUtil.fromJson(row.outline(), BookPlanContent.class);
        var volumes = plans.listVolumes(row.id()).stream().map(BookPlanService::volumeSummary).toList();
        BookPlanContent content = outline == null ? null
                : outline.withChapters(JsonUtil.fromJson(row.cards(), CARD_LIST)).withVolumes(volumes);
        BookContinuationBaseline continuation = row.continuation() == null ? BookContinuationBaseline.empty()
                : JsonUtil.fromJson(row.continuation(), BookContinuationBaseline.class);
        // DEF-17：GENERATING 超过阈值视为卡死（模型侧空转/挂起时 Kafka 消费可持朝一小时），
        // 查询视图给出 stalled 与已用时，前端据此展示异常提示与重试出口；不影响后台真实状态机。
        boolean generating = "GENERATING".equals(row.status());
        long generatingMs = 0;
        if (generating && row.createdAt() != null) {
            generatingMs = Math.max(0, java.time.Duration.between(row.createdAt(), java.time.Instant.now()).toMillis());
        }
        boolean stalled = generating && generatingMs > GENERATING_STALLED_AFTER_MS;
        return new BookPlanVo(row.id(), row.bookId(), row.revision(), row.version(), row.sourcePlanId(), row.status(),
                intent, content, BookPlanValidator.issues(intent, content), row.failure(), continuation,
                wait == null ? null : wait.failureCode(), wait == null ? null : wait.reason(),
                wait == null ? null : wait.retryAt(), stalled, generatingMs);
    }

    /** 卷摘要 */
    private static BookPlanContent.VolumeSummary volumeSummary(BookPlanMapper.Volume volume) {
        return new BookPlanContent.VolumeSummary(
                volume.volumeKey() == null ? null : UUID.fromString(volume.volumeKey()),
                volume.volumeNo(), volume.startOrdinal(), volume.endOrdinal(), volume.goal(),
                volume.mainConflict(), volume.turn(), volume.endChange(), volume.nextCondition(),
                volume.status());
    }
}
