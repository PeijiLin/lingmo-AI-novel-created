package com.linpj.novel.create.module.worldstate.service;

import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.StoryDigestService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上下文组装服务（设计 5.2）：所有 Agent 的上下文统一从这里出，消灭"前端传 worldSetting"模式
 *
 * - worldSetting 以 book_info.world_setting 为唯一事实源；前端仍可传，仅当书籍未配置时生效（覆盖提示）
 * - story_digest / 活跃伏笔 / 人物动态状态 / 章节大纲从 World State 账本组装
 * - 伏笔渲染双口径（B1-8，v2.0 4.4 可见性矩阵 - H4 隔离）：
 *     Writer      → renderActiveThreads（只知"埋什么"，不知"何时收"——防提前兑付）
 *     Planner/Critic → renderPlannerThreads（含回收排期与逾期提醒：规划与审查需要 meta）
 * - 长度预算硬控：总上下文约 8k token（中文 1 字 ≈ 1 token 折算），超预算按优先级裁剪：
 *   风格说明 < story_digest 截断 < 非出场角色 < 历史伏笔；出场角色卡与本章大纲永不裁
 *
 * @author HL
 */
@Service
public class ContextAssemblyService {

    // 长度预算常量与裁剪实现统一收敛于 ContextFieldTrimmer（整书快照路径共用同一裁剪序）

    /** 角色卡片服务 */
    private final CharacterCardsService characterCardsService;
    /** 书籍信息服务 */
    private final BookInfoService bookInfoService;
    /** 故事概要服务 */
    private final StoryDigestService storyDigestService;
    /** 情节线程服务 */
    private final PlotThreadService plotThreadService;
    /** 角色状态服务 */
    private final CharacterStateService characterStateService;
    /** 角色关系服务 */
    private final CharacterRelationshipsService characterRelationshipsService;
    /** 书籍章节服务 */
    private final BookChapterService bookChapterService;
    /** Wiki页面服务 */
    private final WikiPageService wikiPageService;
    /** 特性开关（setter 注入；缺位时目录化恒关，与改造前一致） */
    private com.linpj.novel.create.common.config.properties.PipelineFeatures pipelineFeatures;

    public ContextAssemblyService(CharacterCardsService characterCardsService,
                                  BookInfoService bookInfoService,
                                  StoryDigestService storyDigestService,
                                  PlotThreadService plotThreadService,
                                  CharacterStateService characterStateService,
                                  CharacterRelationshipsService characterRelationshipsService,
                                  BookChapterService bookChapterService,
                                  WikiPageService wikiPageService) {
        this.characterCardsService = characterCardsService;
        this.bookInfoService = bookInfoService;
        this.storyDigestService = storyDigestService;
        this.plotThreadService = plotThreadService;
        this.characterStateService = characterStateService;
        this.characterRelationshipsService = characterRelationshipsService;
        this.bookChapterService = bookChapterService;
        this.wikiPageService = wikiPageService;
    }

    /** 特性开关 setter 注入（离线装配/单测缺位时目录化关闭） */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPipelineFeatures(com.linpj.novel.create.common.config.properties.PipelineFeatures pipelineFeatures) {
        this.pipelineFeatures = pipelineFeatures;
    }

    /** 目录化是否启用（部署值与请求级覆盖合并后的 wikiCatalog；开关服务缺位恒 false） */
    private boolean wikiCatalogEnabled(java.util.Map<String, Boolean> overrides) {
        return pipelineFeatures != null
                && Boolean.TRUE.equals(pipelineFeatures.merged(overrides).get("wikiCatalog"));
    }

    // ------------------------------------------------------------------
    // Writer 上下文
    // ------------------------------------------------------------------

    /**
     * 组装 Writer 上下文
     *
     * @param request 管道请求
     * @param outline 章节大纲（Planner 产物，可空 = Planner 降级直写）
     */
    public WriterContext assembleWriterContext(PipelineRequest request, ChapterOutline outline) {
        TaskContextSnapshot snapshot = snapshotOf(request);
        WriterContext context = new WriterContext();
        context.setBookId(request.getBookId());
        context.setChapterId(request.getChapterId());
        context.setUserInput(request.getUserInput());
        context.setCreationType(request.getCreationType());
        context.setTitle(request.getTitle());
        context.setOutline(outline);
        context.setModelRef(request.getModelRef());
        List<Long> cast = castIds(outline);
        String castKey = castKey(cast);
        boolean catalog = wikiCatalogEnabled(request.getFeatures());
        context.setWorldSetting(snapshot.get("worldSetting", () -> resolveWorldSetting(request)));
        context.setStyle(request.getStyle());
        context.setAuthorDirective(request.getAuthorDirective());
        context.setStoryDigest(snapshot.get("storyDigest", () -> storyDigestService.getDigest(request.getBookId())));
        // M3：正典页卡前置（硬 attrs + provenance 标记 [wiki:id]）——优先于角色卡渲染
        context.setWorldSetting(prepend(
                snapshot.get("wiki:" + catalog + ":" + castKey,
                        () -> renderWikiPages(request, cast, catalog, snapshot)),
                context.getWorldSetting()));
        context.setCharacterInfo(snapshot.get("characters:" + castKey,
                () -> loadCharacterInfo(request, cast, snapshot)));
        context.setCharacterInfo(prepend(
                snapshot.get("relationships:" + castKey,
                        () -> renderRelationships(request, cast, snapshot)),
                context.getCharacterInfo()));
        context.setActivePlotThreads(snapshot.get("threads:writer",
                () -> plotThreadService.renderActiveThreads(request.getBookId())));
        appendCharacterStates(context, snapshot, request.getBookId(), cast, castKey);
        trimToBudget(context);
        return context;
    }

    // ------------------------------------------------------------------
    // Critic 上下文
    // ------------------------------------------------------------------

    /** 组装评审上下文 */
    public CriticContext assembleCriticContext(PipelineRequest request, String draft, ChapterOutline outline) {
        TaskContextSnapshot snapshot = snapshotOf(request);
        CriticContext context = new CriticContext();
        context.setBookId(request.getBookId());
        context.setDraft(draft);
        context.setTitle(request.getTitle());
        context.setModelRef(request.getModelRef());
        List<Long> cast = castIds(outline);
        String castKey = castKey(cast);
        boolean catalog = wikiCatalogEnabled(request.getFeatures());
        context.setWorldSetting(snapshot.get("worldSetting", () -> resolveWorldSetting(request)));
        // M3：正典页卡前置（Critic 审查基准同样以正典为准）
        context.setWorldSetting(prepend(
                snapshot.get("wiki:" + catalog + ":" + castKey,
                        () -> renderWikiPages(request, cast, catalog, snapshot)),
                context.getWorldSetting()));
        context.setCharacterInfo(snapshot.get("characters:" + castKey,
                () -> loadCharacterInfo(request, cast, snapshot)));
        context.setCharacterInfo(prepend(
                snapshot.get("relationships:" + castKey,
                        () -> renderRelationships(request, cast, snapshot)),
                context.getCharacterInfo()));
        context.setStoryDigest(snapshot.get("storyDigest", () -> storyDigestService.getDigest(request.getBookId())));
        // meta 口径：Critic 审查"是否按排期兑付伏笔"需要知道排期（可见性矩阵 ✅）
        context.setActivePlotThreads(snapshot.get("threads:planner",
                () -> plotThreadService.renderPlannerThreads(request.getBookId(), request.getChapterId())));
        context.setOutline(outline);
        context.setUserInput(request.getUserInput());
        context.setCreationType(request.getCreationType());
        context.setStyle(request.getStyle());
        context.setAuthorDirective(request.getAuthorDirective());
        trimToBudget(context);
        return context;
    }

    // ------------------------------------------------------------------
    // Planner 上下文
    // ------------------------------------------------------------------

    /** 组装规划器上下文 */
    public PlannerContext assemblePlannerContext(PipelineRequest request) {
        TaskContextSnapshot snapshot = snapshotOf(request);
        PlannerContext context = new PlannerContext();
        context.setBookId(request.getBookId());
        context.setChapterId(request.getChapterId());
        context.setUserInput(request.getUserInput());
        context.setTitle(request.getTitle());
        context.setModelRef(request.getModelRef());
        boolean catalog = wikiCatalogEnabled(request.getFeatures());
        context.setWorldSetting(snapshot.get("worldSetting", () -> resolveWorldSetting(request)));
        // M3：正典页卡前置（Planner 规划同样以正典为准）
        context.setWorldSetting(prepend(
                snapshot.get("wiki:" + catalog + ":*",
                        () -> renderWikiPages(request, null, catalog, snapshot)),
                context.getWorldSetting()));
        context.setCharacterInfo(snapshot.get("characters:*",
                () -> loadCharacterInfo(request, null, snapshot)));
        context.setCharacterInfo(prepend(
                snapshot.get("relationships:*",
                        () -> renderRelationships(request, null, snapshot)),
                context.getCharacterInfo()));
        context.setStoryDigest(snapshot.get("storyDigest", () -> storyDigestService.getDigest(request.getBookId())));
        // meta 口径：Planner 规划回收时点需要排期与逾期提醒（逾期回灌，B1-3/B1-8）
        context.setActivePlotThreads(snapshot.get("threads:planner",
                () -> plotThreadService.renderPlannerThreads(request.getBookId(), request.getChapterId())));
        context.setCreationType(request.getCreationType());
        context.setStyle(request.getStyle());
        context.setAuthorDirective(request.getAuthorDirective());
        trimToBudget(context);
        return context;
    }

    // ------------------------------------------------------------------
    // 任务级上下文快照（#2 优化）：同请求对象内静态层只装配一次
    // ------------------------------------------------------------------

    /** 取（必要时创建）请求级快照；并发首建由 request 对象锁保护（双检） */
    private static TaskContextSnapshot snapshotOf(PipelineRequest request) {
        TaskContextSnapshot snapshot = request.getContextSnapshot();
        if (snapshot != null) {
            return snapshot;
        }
        synchronized (request) {
            snapshot = request.getContextSnapshot();
            if (snapshot == null) {
                snapshot = new TaskContextSnapshot();
                request.setContextSnapshot(snapshot);
            }
            return snapshot;
        }
    }

    /** 出场角色口径键（null/空 = 全量，与 castIds() 同口径；排序去重避免顺序差异导致缓存未命中） */
    private static String castKey(List<Long> castIds) {
        if (castIds == null || castIds.isEmpty()) {
            return "*";
        }
        return castIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .sorted()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(","));
    }

    // ------------------------------------------------------------------
    // worldSetting 唯一事实源
    // ------------------------------------------------------------------

    /**
     * 世界观解析：优先读 book_info.world_setting（服务端唯一事实源）；
     * 书籍未配置时回退前端传入值（覆盖提示语义）。
     */
    private String resolveWorldSetting(PipelineRequest request) {
        if (request.getBookId() != null) {
            BookInfo bookInfo = bookInfoService.getById(request.getBookId());
            if (bookInfo != null) {
                String world = bookInfo.getWorldSetting();
                String desc = bookInfo.getBookDesc();
                // 建书表单写的是 book_desc，world_setting 目前无写入入口；两者都作为硬约束注入
                if (notBlank(world) && notBlank(desc)) {
                    return world + "\n【作品简介（硬约束，不得违背）】\n" + desc;
                }
                if (notBlank(world)) {
                    return world;
                }
                if (notBlank(desc)) {
                    return "【作品简介（硬约束，不得违背）】\n" + desc;
                }
            }
        }
        return request.getWorldSetting();
    }

    // ------------------------------------------------------------------
    // 角色卡 + 动态状态
    // ------------------------------------------------------------------

    /** castID */
    private List<Long> castIds(ChapterOutline outline) {
        return outline != null && outline.getCharacterIds() != null
                && !outline.getCharacterIds().isEmpty() ? outline.getCharacterIds() : null;
    }

    /**
     * 原始角色卡列表（任务级单次查询）：cast 全量 / 出场角色 / 关系名称解析等
     * 多个渲染口径共享同一次 DB 查询（原来同一任务内最多在角色卡层重复查 4 次）。
     */
    private List<CharacterCardsVo> characterCards(Long bookId, TaskContextSnapshot snapshot) {
        if (bookId == null) {
            return null;
        }
        return snapshot.getTyped("cards:" + bookId,
                () -> characterCardsService.getCharacterCardsByProjectId(bookId));
    }

    /**
     * 加载角色卡（带角色 ID，供大纲/审查引用）。
     * 有出场角色清单时仅加载出场角色（预算裁剪：非出场角色优先裁）。
     */
    private String loadCharacterInfo(PipelineRequest request, List<Long> castIds, TaskContextSnapshot snapshot) {
        if (request.getBookId() == null) {
            return null;
        }
        List<CharacterCardsVo> characters = characterCards(request.getBookId(), snapshot);
        if (characters == null || characters.isEmpty()) {
            return "无角色设定信息。";
        }
        List<CharacterCardsVo> selected = characters;
        if (castIds != null) {
            selected = characters.stream().filter(c -> castIds.contains(c.getId())).toList();
            if (selected.isEmpty()) {
                selected = characters; // 大纲引用的角色卡缺失：回退全量
            }
        }
        return selected.stream()
                .map(c -> String.format(
                        "角色ID: %d\n角色名: %s\n描述: %s\n性格: %s\n外貌: %s\n背景: %s\n能力: %s\n弱点: %s\n目标: %s\n---\n",
                        c.getId(), c.getName(), c.getDescription(), c.getPersonality(), c.getAppearance(),
                        c.getBackground(), c.getAbilities(), c.getWeaknesses(), c.getGoals()))
                .reduce("", String::concat);
    }

    /** 关系块前置到角色信息头部：预算兜底截断保头时，关系不会被先裁掉 */
    private static String prepend(String block, String body) {
        if (block == null || block.isBlank()) {
            return body;
        }
        return body == null || body.isBlank() ? block : block + "\n" + body;
    }

    /**
     * 渲染正典页卡（M3：黑板的权威依据，ADR-2 正典层）。
     * 出场角色对应 CHARACTER 页必注入；非 CHARACTER 页（WORLD_RULE 等）全量注入。
     * 预算兜底时硬 attrs 不裁（canonical 描述可截断）——renderPages 内部已实现分层截断。
     */
    /** 目录模式渲染：只给标题 + 首行摘要 + wiki_id 溯源标记，正文靠检索按需取（省 token 最大的一刀） */
    private String renderWikiCatalog(List<NovelWikiPage> pages, List<Long> pageIds) {
        StringBuilder sb = new StringBuilder("【正典页目录（下列 id 为正典溯源标记，全文细节按需检索）】\n");
        for (NovelWikiPage page : pages) {
            if (!pageIds.contains(page.getId())) {
                continue;
            }
            sb.append("- [wiki:").append(page.getId()).append("] ").append(page.getTitle());
            String summary = firstLine(page.getCanonical());
            if (notBlank(summary)) {
                sb.append("：").append(summary.length() > 80 ? summary.substring(0, 80) + "…" : summary);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** 取文本首个非空行（目录摘要用） */
    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                return line.trim();
            }
        }
        return "";
    }

    /** 渲染Wiki页面 */
    private String renderWikiPages(PipelineRequest request, List<Long> castIds, boolean catalog, TaskContextSnapshot snapshot) {
        if (request.getBookId() == null) {
            return null;
        }
        List<NovelWikiPage> pages;
        try {
            // 任务级单次查询：Planner（*口径）与 Writer/Critic（cast 口径）共享同一份正典页
            pages = snapshot.getTyped("canonPages:" + request.getBookId(),
                    () -> wikiPageService.listCanonPages(request.getBookId()));
        } catch (Exception e) {
            return null; // Wiki 通道故障：宁缺勿错，不阻塞创作
        }
        if (pages == null || pages.isEmpty()) {
            return null;
        }
        // 出场角色过滤：CHARACTER 页按 castIds 取，其余类型全量
        List<Long> pageIds;
        if (castIds != null && !castIds.isEmpty()) {
            pageIds = pages.stream()
                    .filter(page -> !"CHARACTER".equals(page.getEntityType())
                            || (page.getEntityId() != null && castIds.contains(page.getEntityId())))
                    .map(NovelWikiPage::getId)
                    .toList();
        } else {
            pageIds = pages.stream().map(NovelWikiPage::getId).toList();
        }
        if (pageIds.isEmpty()) {
            return null;
        }
        if (catalog) {
            return renderWikiCatalog(pages, pageIds);
        }
        return wikiPageService.renderPages(request.getBookId(), pageIds);
    }

    /**
     * 渲染当前生效的角色关系边（P0：让模型看到“谁和谁是什么关系”，减少称谓/立场幻觉）。
     * 章号不可得时只注入长期有效边；出场角色过滤沿用大纲口径。
     */
    private String renderRelationships(PipelineRequest request, List<Long> castIds, TaskContextSnapshot snapshot) {
        if (request.getBookId() == null) {
            return null;
        }
        Integer chapterNum = resolveChapterNum(request.getChapterId());
        List<CharacterRelationships> edges;
        try {
            edges = characterRelationshipsService.listActive(request.getBookId(), chapterNum);
        } catch (Exception e) {
            return null; // 关系通道故障：宁缺勿错，不阻塞创作
        }
        if (edges == null || edges.isEmpty()) {
            return null;
        }
        if (castIds != null && !castIds.isEmpty()) {
            edges = edges.stream()
                    .filter(edge -> castIds.contains(edge.getFromCharacterId())
                            || castIds.contains(edge.getToCharacterId()))
                    .toList();
        }
        if (edges.isEmpty()) {
            return null;
        }
        Map<Long, String> names = new LinkedHashMap<>();
        try {
            List<CharacterCardsVo> cards = characterCards(request.getBookId(), snapshot);
            if (cards != null) {
                cards.stream().filter(c -> c.getId() != null && notBlank(c.getName()))
                        .forEach(c -> names.put(c.getId(), c.getName()));
            }
        } catch (Exception e) {
            // 角色名解析失败时退化为角色 ID，不影响关系语义
        }
        String header = chapterNum == null
                ? "【长期有效角色关系】"
                : "【当前生效角色关系（第" + chapterNum + "章）】";
        List<CharacterRelationships> sorted = edges.stream()
                .sorted(Comparator.comparing((CharacterRelationships e) -> nameOf(names, e.getFromCharacterId()))
                        .thenComparing(e -> nameOf(names, e.getToCharacterId())))
                .toList();
        StringBuilder sb = new StringBuilder(header).append('\n');
        for (CharacterRelationships edge : sorted) {
            if (edge.getRelationshipType() == null || edge.getRelationshipType().isBlank()) {
                continue;
            }
            sb.append("- ")
                    .append(nameOf(names, edge.getFromCharacterId()))
                    .append(" → ")
                    .append(nameOf(names, edge.getToCharacterId()))
                    .append("：")
                    .append(edge.getRelationshipType());
            if (notBlank(edge.getDescription())) {
                sb.append("（").append(truncate(edge.getDescription(), 80)).append("）");
            }
            if (edge.getIntensity() != null) {
                sb.append(" [强度").append(edge.getIntensity()).append(']');
            }
            sb.append('\n');
        }
        sb.append("（关系以此为准，不得自行新增或改写；关系变化须由剧情推进并由归档更新）\n");
        return sb.toString();
    }

    /** 解析章节数量 */
    private Integer resolveChapterNum(Long chapterId) {
        if (chapterId == null) {
            return null;
        }
        try {
            BookChapter chapter = bookChapterService.getById(chapterId);
            return chapter == null ? null : chapter.getChapterNum();
        } catch (Exception e) {
            return null;
        }
    }

    /** 名称 */
    private static String nameOf(Map<Long, String> names, Long id) {
        if (id == null) {
            return "未知角色";
        }
        String name = names.get(id);
        return name == null ? "角色#" + id : name;
    }

    /** 截断 */
    private static String truncate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, max) + "…";
    }

    /** 出场角色动态状态并入 characterInfo（角色卡静态设定 + character_state 当前态；状态渲染走任务级快照） */
    private void appendCharacterStates(WriterContext context, TaskContextSnapshot snapshot,
                                       Long bookId, List<Long> castIds, String castKey) {
        String states = snapshot.get("states:" + castKey,
                () -> characterStateService.renderStates(bookId, castIds));
        if (notBlank(states)) {
            context.setCharacterInfo(
                    (notBlank(context.getCharacterInfo()) ? context.getCharacterInfo() + "\n" : "")
                            + "【出场角色当前动态状态】\n" + states);
        }
    }

    // ------------------------------------------------------------------
    // 长度预算硬控（裁剪顺序从后往前：风格 < digest 截断 < 非出场角色 < 历史伏笔）
    // ------------------------------------------------------------------

    /** 把共用预算裁剪结果写回 WriterContext（只计量部分不裁：用户输入） */
    private void trimToBudget(WriterContext context) {
        var fields = ContextFieldTrimmer.trim(new ContextFieldTrimmer.Fields(
                context.getWorldSetting(), context.getCharacterInfo(), context.getStoryDigest(),
                context.getActivePlotThreads(), context.getStyle(), len(context.getUserInput())));
        context.setWorldSetting(fields.worldSetting());
        context.setCharacterInfo(fields.characterInfo());
        context.setStoryDigest(fields.storyDigest());
        context.setActivePlotThreads(fields.activePlotThreads());
        context.setStyle(fields.style());
    }

    /** Critic 上下文预算：待审正文只计量不裁剪（审查基准），其余同优先级裁剪 */
    private void trimToBudget(CriticContext context) {
        var fields = ContextFieldTrimmer.trim(new ContextFieldTrimmer.Fields(
                context.getWorldSetting(), context.getCharacterInfo(), context.getStoryDigest(),
                context.getActivePlotThreads(), context.getStyle(),
                len(context.getUserInput()) + len(context.getDraft())));
        context.setWorldSetting(fields.worldSetting());
        context.setCharacterInfo(fields.characterInfo());
        context.setStoryDigest(fields.storyDigest());
        context.setActivePlotThreads(fields.activePlotThreads());
        context.setStyle(fields.style());
    }

    /** Planner 上下文预算：角色列表是 characterIds 的选择基准，仅极端兜底时按溢出硬截 */
    private void trimToBudget(PlannerContext context) {
        var fields = ContextFieldTrimmer.trim(new ContextFieldTrimmer.Fields(
                context.getWorldSetting(), context.getCharacterInfo(), context.getStoryDigest(),
                context.getActivePlotThreads(), context.getStyle(), len(context.getUserInput())));
        context.setWorldSetting(fields.worldSetting());
        context.setCharacterInfo(fields.characterInfo());
        context.setStoryDigest(fields.storyDigest());
        context.setActivePlotThreads(fields.activePlotThreads());
        context.setStyle(fields.style());
    }

    /**
     * 带正典块感知的硬截断（实现收敛于 ContextFieldTrimmer；保留包级入口供既有测试直调）。
     */
    static String wikiAwareHardCap(String worldSetting) {
        return ContextFieldTrimmer.wikiAwareHardCap(worldSetting);
    }

    /** len */
    private static int len(String s) {
        return s == null ? 0 : s.length();
    }

    /** 不空白 */
    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** 兼容重载：现有 FAST 链路 AiChatRequest（NovelAICreationService 后续可切换到此） */
    public WriterContext assembleWriterContext(AiChatRequest request) {
        return assembleWriterContext(PipelineRequest.from(request), null);
    }
}
