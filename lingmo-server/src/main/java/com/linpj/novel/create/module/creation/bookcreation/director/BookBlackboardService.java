package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Chapter;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper.Run;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.pojo.BookCreationPlanChapter;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.common.utils.ChapterText;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.postgresql.util.PGobject;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * A3.2 任务黑板：当前整书任务的协作视图（聚合正式账本与候选层，只读投影）。
 *
 * 数据分层（设计 4.4）：
 * - 正式层：已采用正文与 M11 结算后的正式状态（story_digest、事件时间线）——只在作者采用后变化；
 * - 候选层：当前任务内未采用的候选摘要、连续性状态与问题——随候选替换变化，不入正式账本；
 * - 计划层（2026-12-07 真实复跑补齐）：执行章卡（标题/目标/转折/故事时间）——优先读取 REFINE_CHAPTER
 *   产出的最新执行章卡修订，缺失时回退原始规划章卡并透出 cardRevision；导演/规划者可读完整规划，
 *   Writer/Critic 仍按当前章截断；未来事件在提示词层面标注为意图。
 *
 * blackboardRevision：由 Mapper 在候选替换等有效变化事务内递增；心跳与页面轮询不递增。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookBlackboardService {
    /** SUMMARYEXCERPT */
    private static final int SUMMARY_EXCERPT = 400;

    /** 书籍创建运行数据访问接口 */
    private final BookCreationRunMapper runs;
    /** 计划 */
    private final BookPlanMapper plans;
    /** 执行章卡修订查询（优先于原始规划卡） */
    private final BookChapterExecutionMapper executionCards;

    @org.springframework.beans.factory.annotation.Autowired
    public BookBlackboardService(BookCreationRunMapper runs, BookPlanMapper plans,
                                 BookChapterExecutionMapper executionCards) {
        this.runs = runs;
        this.plans = plans;
        this.executionCards = executionCards;
    }

    /** 兼容装配（单测无执行章卡表依赖）：仅读规划章卡 */
    public BookBlackboardService(BookCreationRunMapper runs, BookPlanMapper plans) {
        this(runs, plans, null);
    }

    /** 兼容装配（单测/离线无规划卡依赖）：计划层为空 */
    public BookBlackboardService(BookCreationRunMapper runs) {
        this(runs, null, null);
    }

    /** Viewer角色枚举 */
    public enum ViewerRole { DIRECTOR, PLANNER, WRITER, CRITIC, AUTHOR }

    /** 黑板章节条目：候选层信息（未采用内容不透出全文，仅摘要）+ 计划层/细化执行章卡摘要与版本号。chapterKey 供导演决策引用。 */
    public record BoardChapter(int ordinal, String status, boolean adopted, int attempt, boolean continuityReady,
                               Integer actualWords, String summaryExcerpt, String failure, String chapterKey,
                               String title, String objective, String plotTurn, String storyTime,
                               Integer targetWords, Integer cardRevision) {}

    /** 黑板快照：版本 + 分层内容；未采用候选只进候选层 */
    public record Blackboard(long blackboardRevision, long runVersion, String runStatus, int startOrdinal,
                             int endOrdinal, List<BoardChapter> chapters) {}

    private record ResolvedCard(ChapterCard card, Integer revision) {}

    /**
     * 读取某角色的任务黑板。
     *
     * @param currentOrdinal WRITER/CRITIC 的可见边界：大于此章序的章节被裁剪（无 currentChapter 时不裁剪）
     */
    public Blackboard read(long bookId, long runId, ViewerRole role, Integer currentOrdinal) {
        Run run = runs.find(bookId, runId);
        if (run == null) {
            throw conflict("整书任务不存在");
        }
        boolean crop = (role == ViewerRole.WRITER || role == ViewerRole.CRITIC) && currentOrdinal != null;
        List<BoardChapter> chapters = new ArrayList<>();
        for (Chapter chapter : runs.chapters(runId)) {
            if (crop && chapter.ordinal() > currentOrdinal) {
                continue; // 未来章对 Writer/Critic 不可见，也不能从标题/字数侧信道泄露
            }
            boolean adopted = "ADOPTED".equals(chapter.status());
            int words = chapter.candidateId() == null || chapter.content() == null
                    ? 0 : ChapterText.countWords(chapter.content());
            ResolvedCard resolved = resolveCard(runId, run.planId(), chapter);
            ChapterCard card = resolved.card();
            chapters.add(new BoardChapter(chapter.ordinal(), chapter.status(), adopted, chapter.attempt(),
                    chapter.continuityReady(), words, excerpt(chapter), chapter.taskError(), chapter.chapterKey(),
                    card == null ? null : card.title(), card == null ? null : card.objective(),
                    card == null ? null : card.plotTurn(), card == null ? null : card.storyTime(),
                    card == null ? null : card.targetWords(), resolved.revision()));
        }
        return new Blackboard(run.blackboardRevision(), run.version(), run.status(), run.startOrdinal(),
                run.endOrdinal(), List.copyOf(chapters));
    }

    /** 优先读取细化后的执行章卡（带修订版本号），不存在时回退原始规划章卡。 */
    private ResolvedCard resolveCard(long runId, long planId, Chapter chapter) {
        if (executionCards != null && chapter.chapterKey() != null && !chapter.chapterKey().isBlank()) {
            try {
                BookChapterExecutionMapper.Card latest = executionCards.latestCard(runId, chapter.chapterKey());
                if (latest != null && latest.card() != null && !latest.card().isBlank()) {
                    ChapterCard parsed = JsonUtil.fromJson(latest.card(), ChapterCard.class);
                    if (parsed != null) {
                        return new ResolvedCard(parsed, latest.revision());
                    }
                }
            } catch (RuntimeException ignored) {
                // 执行章卡解析异常时降级回退规划卡，不阻塞黑板读取
            }
        }
        ChapterCard plan = planCard(planId, chapter.ordinal());
        return plan == null ? new ResolvedCard(null, null) : new ResolvedCard(plan, 1);
    }

    /** 计划层章卡（优先直接读数据库 text JSON；回退 entity 时正确序列化 JsonbTypeHandler 解析出的 Map） */
    private ChapterCard planCard(long planId, int ordinal) {
        if (plans == null) {
            return null;
        }
        try {
            String rawText = plans.cardJson(planId, ordinal);
            if (rawText != null && !rawText.isBlank()) {
                ChapterCard parsed = JsonUtil.fromJson(rawText, ChapterCard.class);
                if (parsed != null) {
                    return parsed;
                }
            }
        } catch (RuntimeException ignored) {
            // 降级尝试 entity 通道（兼容旧单测与异常字段）
        }
        try {
            BookCreationPlanChapter row = plans.card(planId, ordinal);
            if (row == null || row.getCard() == null) {
                return null;
            }
            Object raw = row.getCard();
            String json;
            if (raw instanceof PGobject pg) {
                json = pg.getValue();
            } else if (raw instanceof String text) {
                json = text;
            } else {
                json = JsonUtil.toJson(raw);
            }
            if (json == null || json.isBlank()) {
                return null;
            }
            return JsonUtil.fromJson(json, ChapterCard.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** excerpt */
    private static String excerpt(Chapter chapter) {
        if (chapter.candidateId() == null || chapter.content() == null) {
            return null;
        }
        String text = chapter.content().strip();
        return text.length() <= SUMMARY_EXCERPT ? text : text.substring(0, SUMMARY_EXCERPT);
    }

    /** 冲突 */
    private static com.linpj.novel.create.common.exception.BusinessException conflict(String message) {
        return new com.linpj.novel.create.common.exception.BusinessException(
                com.linpj.novel.create.common.exception.ErrorCode.CONFLICT_ERROR, message);
    }
}
