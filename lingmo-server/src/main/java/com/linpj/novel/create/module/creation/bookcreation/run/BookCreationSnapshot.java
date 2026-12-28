package com.linpj.novel.create.module.creation.bookcreation.run;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.linpj.novel.create.module.worldstate.pojo.NovelPlotThread;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PlannerContext;
import com.linpj.novel.create.module.creation.pipeline.model.Scene;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts;
import com.linpj.novel.create.module.worldstate.rule.RuleCheckContext;
import com.linpj.novel.create.module.worldstate.rule.RuleStage;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ContextFieldTrimmer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuity;

/** The server-owned input shared by every model call and rule check for one candidate. */
public record BookCreationSnapshot(int schemaVersion, long runId, long bookId, long planId, long planVersion,
                                   UUID chapterKey, int ordinal, int cardRevision, ChapterCard card,
                                   Long placeholderId, Long placeholderRevision,
                                   String pov, String style, List<String> lockedConstraints, String worldSetting,
                                   List<PriorDraft> priorDrafts, List<Wiki> wiki, List<PriorCandidate> priorCandidates,
                                   FrozenRuleFacts ruleFacts, List<Evidence> evidence, boolean similarityDegraded,
                                   RewriteSource rewriteSource, BookOutline bookOutline) {
    public BookCreationSnapshot(int schemaVersion, long runId, long bookId, long planId, long planVersion,
                                UUID chapterKey, int ordinal, int cardRevision, ChapterCard card,
                                Long placeholderId, Long placeholderRevision, String pov, String style,
                                List<String> lockedConstraints, String worldSetting, List<PriorDraft> priorDrafts,
                                List<Wiki> wiki, List<PriorCandidate> priorCandidates, FrozenRuleFacts ruleFacts,
                                List<Evidence> evidence, boolean similarityDegraded) {
        this(schemaVersion, runId, bookId, planId, planVersion, chapterKey, ordinal, cardRevision, card, placeholderId,
                placeholderRevision, pov, style, lockedConstraints, worldSetting, priorDrafts, wiki, priorCandidates,
                ruleFacts, evidence, similarityDegraded, null, null);
    }

    /** 旧构造器兼容：无全书大纲字段。 */
    public BookCreationSnapshot(int schemaVersion, long runId, long bookId, long planId, long planVersion,
                                UUID chapterKey, int ordinal, int cardRevision, ChapterCard card,
                                Long placeholderId, Long placeholderRevision, String pov, String style,
                                List<String> lockedConstraints, String worldSetting, List<PriorDraft> priorDrafts,
                                List<Wiki> wiki, List<PriorCandidate> priorCandidates, FrozenRuleFacts ruleFacts,
                                List<Evidence> evidence, boolean similarityDegraded, RewriteSource rewriteSource) {
        this(schemaVersion, runId, bookId, planId, planVersion, chapterKey, ordinal, cardRevision, card, placeholderId,
                placeholderRevision, pov, style, lockedConstraints, worldSetting, priorDrafts, wiki, priorCandidates,
                ruleFacts, evidence, similarityDegraded, rewriteSource, null);
    }

    /** 重写来源记录类 */
    public record RewriteSource(long candidateId, String text, String feedback) {}
    /** 书籍大纲记录类 */
    public record BookOutline(String mainPlot, List<String> characterArcs, String endingDirection) {}
    /** Prior草稿记录类 */
    public record PriorDraft(long id, int ordinal, long revision, String title, String excerpt) {}
    /** Wiki记录类 */
    public record Wiki(long id, int version, String title, String canonical) {}
    /** Prior候选记录类 */
    public record PriorCandidate(long id, UUID chapterKey, int ordinal, int revision, long snapshotId,
                                 String excerpt, JsonElement continuity, String storyTime) {}
    /** 证据记录类 */
    public record Evidence(String kind, long id, Integer seq, Long pageId, Long anchorId, Integer chapterOrdinal,
                           String sourceVersion, String text) {}

    /** instruction */
    public String instruction() {
        return "第 " + ordinal + " 章。目标：" + card.objective() + "\n本章转折：" + card.plotTurn()
                + "\n故事时间：" + card.storyTime() + "\n目标字数：" + card.targetWords()
                + "\n视角：" + (pov == null ? "依章卡与前文" : pov)
                + "\n必须遵守的约束：" + String.join("；", lockedConstraints)
                + outlinePrompt()
                + (rewriteSource == null ? "" : "\n作者对重写的反馈（同时遵守已锁定约束）：" + rewriteSource.feedback());
    }

    /** 大纲提示词 */
    private String outlinePrompt() {
        if (bookOutline == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        if (bookOutline.mainPlot() != null && !bookOutline.mainPlot().isBlank()) {
            text.append("\n全书主线（既定，不得矛盾）：").append(bookOutline.mainPlot());
        }
        if (bookOutline.endingDirection() != null && !bookOutline.endingDirection().isBlank()) {
            text.append("\n全书结局方向（既定）：").append(bookOutline.endingDirection());
        }
        if (bookOutline.characterArcs() != null && !bookOutline.characterArcs().isEmpty()) {
            text.append("\n人物弧光（既定）：").append(String.join("；", bookOutline.characterArcs()));
        }
        return text.length() > 1200 ? text.substring(0, 1200) : text.toString();
    }

    /** 大纲 */
    public ChapterOutline outline() {
        var outline = new ChapterOutline();
        outline.setChapterTitle(card.title());
        outline.setSynopsis(card.objective());
        var scene = new Scene();
        scene.setConflict(card.objective());
        scene.setOutcome(card.plotTurn());
        outline.setScenes(List.of(scene));
        return outline;
    }

    /** L6 提档生效模式：章卡指定 REFINED/PRECISE 时提档，其余按 STANDARD 候选拓扑。 */
    public CreationMode effectiveMode() {
        var quality = card == null ? null : card.qualityMode();
        return quality == CreationMode.REFINED || quality == CreationMode.PRECISE
                ? quality : CreationMode.STANDARD;
    }

    /** 请求 */
    public PipelineRequest request() {
        var request = new PipelineRequest();
        request.setBookId(bookId);
        request.setTitle(card.title());
        request.setUserInput(instruction());
        request.setCreationType("续写");
        request.setTargetWordCount(card.targetWords());
        request.setPov(pov);
        request.setStyle(style);
        request.setMode(effectiveMode());
        return request;
    }

    /** L6 Planner 上下文：全部取自冻结快照（不读正式账本），与 Writer 同源；字段走与工作台同一长度预算 */
    public PlannerContext plannerContext() {
        var context = new PlannerContext();
        context.setBookId(bookId);
        context.setChapterId(placeholderId);
        String instruction = instruction();
        context.setUserInput(instruction);
        context.setTitle(card.title());
        var fields = budgetedFields(len(instruction));
        context.setWorldSetting(fields.worldSetting());
        context.setCharacterInfo(fields.characterInfo());
        context.setStoryDigest(fields.storyDigest());
        context.setActivePlotThreads(fields.activePlotThreads());
        context.setCreationType("续写");
        context.setStyle(fields.style());
        return context;
    }

    /** 写作者 */
    public WriterContext writer(ChapterOutline outline) {
        var context = new WriterContext();
        context.setBookId(bookId);
        context.setTitle(card.title());
        String instruction = instruction();
        String evidence = evidencePrompt();
        context.setUserInput(instruction);
        context.setCreationType("续写");
        var fields = budgetedFields(len(instruction) + len(evidence));
        context.setWorldSetting(fields.worldSetting());
        context.setStyle(fields.style());
        context.setOutline(outline);
        context.setStoryDigest(fields.storyDigest());
        context.setCharacterInfo(fields.characterInfo());
        context.setActivePlotThreads(fields.activePlotThreads());
        context.setFrozenEvidence(evidence);
        return context;
    }

    /** 评审 */
    public CriticContext critic(String draft, ChapterOutline outline) {
        var context = new CriticContext();
        context.setBookId(bookId);
        context.setTitle(card.title());
        context.setDraft(draft);
        String instruction = instruction();
        String evidence = evidencePrompt();
        context.setUserInput(instruction);
        context.setCreationType("续写");
        var fields = budgetedFields(len(instruction) + len(evidence) + len(draft));
        context.setWorldSetting(fields.worldSetting());
        context.setStyle(fields.style());
        context.setOutline(outline);
        context.setStoryDigest(fields.storyDigest());
        context.setCharacterInfo(fields.characterInfo());
        context.setActivePlotThreads(fields.activePlotThreads());
        context.setFrozenEvidence(evidence);
        return context;
    }

    /** 对快照五字段套用与工作台同一长度预算（指令/证据/待审稿只计量不裁剪） */
    private ContextFieldTrimmer.Fields budgetedFields(int otherChars) {
        return ContextFieldTrimmer.trim(new ContextFieldTrimmer.Fields(worldSetting, characterPrompt(),
                continuityPrompt(), plotPrompt(), style, otherChars));
    }

    /** null 安全长度 */
    private static int len(String s) {
        return s == null ? 0 : s.length();
    }

    /** 非空白判断（角色简报人设段用） */
    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** 规则 */
    public RuleCheckContext rules(String draft, ChapterOutline outline) {
        var context = RuleCheckContext.of(RuleStage.DRAFT);
        context.setBookId(bookId);
        context.setChapterOrdinal(ordinal);
        context.setDraft(draft);
        context.setTargetWordCount(card.targetWords());
        context.setPov(pov);
        context.setOutline(outline);
        context.setFrozenFacts(ruleFacts);
        context.setExemptedRules(ruleFacts.exempted());
        context.setProtectedRules(ruleFacts.protectedRules());
        return context;
    }

    /** 提取上下文 */
    public String extractionContext() {
        return continuityPrompt() + "\n【冻结设定与证据】\n" + java.util.Objects.toString(worldSetting, "")
                + "\n" + evidencePrompt();
    }

    public boolean hasPriorContinuity() {
        return priorCandidates.stream().anyMatch(d -> candidatePrecedes(d) && d.continuity() != null
                && !d.continuity().isJsonNull());
    }

    /** 候选Precedes */
    private boolean candidatePrecedes(PriorCandidate draft) {
        if (BookContinuity.forwardRelative(card.storyTime())) {
            return priorCandidates.stream().filter(d -> d.ordinal() > draft.ordinal())
                    .allMatch(d -> BookContinuity.forwardRelative(d.storyTime()));
        }
        return BookContinuity.reaches(card.storyTime(), draft.storyTime());
    }

    /** 连续性提示词 */
    private String continuityPrompt() {
        StringBuilder text = new StringBuilder();
        if (BookContinuity.adoptedCanAnchor(card.storyTime(), priorCandidates)) {
            priorDrafts.stream().filter(d -> d.excerpt() != null).forEach(d ->
                    text.append("已采用的阅读前文（故事时间需核实）第").append(d.ordinal()).append("章 ").append(d.title())
                            .append('\n').append(d.excerpt()).append("\n\n"));
        } else if (!priorDrafts.isEmpty()) {
            text.append("已采用正文缺少可验证的故事时间，涉及其人物位置、已知事实或事件时点的关键判断须保留不确定性。\n");
        }
        priorCandidates.stream().filter(this::candidatePrecedes)
                .sorted(Comparator.comparing((PriorCandidate d) -> BookContinuity.storyPosition(card.storyTime(), d.storyTime()),
                        Comparator.nullsLast(Comparator.naturalOrder())).thenComparingInt(PriorCandidate::ordinal)).forEach(d -> {
            String source = "第" + d.ordinal() + "章（故事时间：" + java.util.Objects.toString(d.storyTime(), "未记录") + "）";
            if (d.excerpt() != null) {
                text.append("前序候选").append(source).append('\n').append(d.excerpt()).append("\n\n");
            }
            if (d.continuity() != null && !d.continuity().isJsonNull()) {
                var state = JsonUtil.fromJson(d.continuity().toString(), BookContinuity.State.class);
                if (state != null && state.schemaVersion() == 1 && state.facts() != null) {
                    text.append(source).append("连续性：").append(state.summary()).append('\n');
                    state.facts().forEach(fact -> text.append(fact.kind()).append(' ').append(fact.subject())
                            .append("：").append(fact.detail()).append('\n'));
                }
            }
        });
        return text.toString();
    }

    /** 证据提示词 */
    private String evidencePrompt() {
        boolean adopted = BookContinuity.adoptedCanAnchor(card.storyTime(), priorCandidates);
        return evidence.stream().filter(e -> !"DRAFT".equals(e.kind()) || adopted)
                .map(e -> "[" + e.kind() + ":" + e.id() + "@" + e.sourceVersion()
                + "]\n" + e.text()).collect(Collectors.joining("\n\n"));
    }

    /** 角色简报：冻结角色卡人设投影（性格/背景/目标）+ 硬事实（生死/位置/物品）；无位置角色保留并标「未定」 */
    private String characterPrompt() {
        StringBuilder text = new StringBuilder();
        ruleFacts.characters().forEach(character -> {
            long id = character.getId();
            java.util.List<String> parts = new java.util.ArrayList<>();
            if (notBlank(character.getPersonality())) {
                parts.add("性格=" + character.getPersonality());
            }
            if (notBlank(character.getBackground())) {
                parts.add("背景=" + character.getBackground());
            }
            if (notBlank(character.getGoals())) {
                parts.add("目标=" + character.getGoals());
            }
            parts.add("生死=" + ruleFacts.alive().get(id));
            var location = ruleFacts.locations().get(id);
            parts.add("位置=" + (location != null ? location.location() : "未定"));
            parts.add("物品=" + ruleFacts.heldItems().get(id));
            text.append(character.getName()).append("：").append(String.join("，", parts)).append('\n');
        });
        return text.toString();
    }

    /** 情节提示词 */
    private String plotPrompt() {
        return ruleFacts.activeThreads().stream().map(NovelPlotThread::getDescription)
                .filter(java.util.Objects::nonNull).collect(Collectors.joining("\n"));
    }

    /** 指纹 */
    public static String fingerprint(String json) {
        try {
            byte[] bytes = canonical(JsonParser.parseString(json)).toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** canonical */
    private static JsonElement canonical(JsonElement value) {
        if (value.isJsonObject()) {
            var object = new JsonObject();
            value.getAsJsonObject().entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> object.add(entry.getKey(), canonical(entry.getValue())));
            return object;
        }
        if (value.isJsonArray()) {
            var array = new JsonArray();
            value.getAsJsonArray().forEach(element -> array.add(canonical(element)));
            return array;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            return new JsonPrimitive(value.getAsBigDecimal().stripTrailingZeros());
        }
        return value;
    }
}
