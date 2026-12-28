package com.linpj.novel.create.module.creation.agent;

import com.linpj.novel.create.module.creation.agent.runtime.AgentFence;
import com.linpj.novel.create.module.creation.agent.runtime.AgentResult;
import com.linpj.novel.create.module.creation.agent.runtime.AgentRuntime;
import com.linpj.novel.create.module.creation.agent.runtime.AgentTask;
import com.linpj.novel.create.module.creation.agent.runtime.DeliverableContract;
import com.linpj.novel.create.module.creation.agent.tool.BlackboardReadTool;
import com.linpj.novel.create.module.creation.agent.tool.CanonQueryTool;
import com.linpj.novel.create.module.creation.agent.tool.SummaryGetTool;
import com.linpj.novel.create.module.creation.agent.tool.WikiGetTool;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationAction;
import com.linpj.novel.create.module.creation.bookcreation.model.BookCreationDecisionContext;
import com.linpj.novel.create.module.creation.bookcreation.model.BookDirectorDecision;
import com.linpj.novel.create.module.creation.pipeline.model.ModelRef;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.ai.chat.client.ChatClient;
import com.linpj.novel.create.common.gateway.LlmGateway;
import com.linpj.novel.create.common.gateway.ModelTask;
import com.linpj.novel.create.common.gateway.ChatClientFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.linpj.novel.create.module.creation.agent.support.ModelCallLog;
import com.linpj.novel.create.module.creation.agent.support.ModelCallRecorder;

/**
 * A2 整书导演 Agent：一个有界决策回合。
 *
 * <p>复用 {@link AgentRuntime} 的工具协议与围栏；每回合只交付一个
 * {@link BookDirectorDecision}。工具全部只读，身份（作品/任务/角色）由服务端注入，
 * 模型参数不能指定执行身份或授权级别。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorAgent {
    /** 日志 */
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BookDirectorAgent.class);

    /** NAME */
    public static final String NAME = "BOOK_DIRECTOR";
    /** TOOLS集合 */
    public static final Set<String> TOOLS = Set.of(BlackboardReadTool.NAME, CanonQueryTool.NAME,
            SummaryGetTool.NAME, WikiGetTool.NAME);

    /** 对话客户端 */
    private final ChatClient chatClient;
    /** 网关 */
    private final LlmGateway gateway;
    /** 模型调用日志 */
    private final ModelCallLog modelCallLog;
    /** 智能体运行时 */
    private final AgentRuntime agentRuntime;
    /** 最大值步骤 */
    private final int maxSteps;
    /** 令牌预算 */
    private final long tokenBudget;
    /** wall时钟毫秒 */
    private final long wallClockMs;
    /** 黑板 */
    private final BookBlackboardService blackboards;

    @Autowired
    public BookDirectorAgent(LlmGateway gateway, ModelCallLog modelCallLog, AgentRuntime agentRuntime,
                             BookDirectorProperties properties, BookBlackboardService blackboards) {
        this.gateway = gateway;
        this.modelCallLog = modelCallLog;
        this.agentRuntime = agentRuntime;
        this.maxSteps = properties.getMaxSteps();
        this.tokenBudget = properties.getTokenBudget();
        this.wallClockMs = properties.getWallClockMs();
        this.blackboards = blackboards;
        this.chatClient = ChatClientFactory.recorded(gateway.chatModel(ModelTask.PIPELINE), NAME, modelCallLog);
    }

    /** 测试装配：直传 ChatClient（脚本化模型替身）。 */
    BookDirectorAgent(ChatClient chatClient, AgentRuntime agentRuntime, int maxSteps, long tokenBudget,
                      long wallClockMs) {
        this(chatClient, agentRuntime, maxSteps, tokenBudget, wallClockMs, null);
    }

    /** 书籍导演智能体 */
    BookDirectorAgent(ChatClient chatClient, AgentRuntime agentRuntime, int maxSteps, long tokenBudget,
                      long wallClockMs, BookBlackboardService blackboards) {
        if (maxSteps < 1 || tokenBudget < 1 || wallClockMs < 1) {
            throw new IllegalArgumentException("导演回合围栏必须为正数");
        }
        this.gateway = null;
        this.modelCallLog = null;
        this.chatClient = chatClient;
        this.agentRuntime = agentRuntime;
        this.maxSteps = maxSteps;
        this.tokenBudget = tokenBudget;
        this.wallClockMs = wallClockMs;
        this.blackboards = blackboards;
    }

    /** 测试装配预置客户端优先；生产装配时用户自配引用经网关现建，平台引用用构造期客户端。 */
    private ChatClient clientFor(ModelRef ref) {
        if (gateway == null || ref == null || ref.isPlatform()) {
            return chatClient;
        }
        return ChatClientFactory.recorded(gateway.chatModel(ModelTask.PIPELINE, ref), NAME, modelCallLog);
    }

    /** 判定 */
    public BookDirectorDecision decide(BookCreationDecisionContext context) {
        return decide(context, null);
    }

    /** 判定 */
    public BookDirectorDecision decide(BookCreationDecisionContext context, ModelRef ref) {
        var task = new AgentTask(context.executionIdentity().taskId(),
                "DIRECTOR:" + context.executionIdentity().taskId(),
                AgentFence.of(maxSteps, tokenBudget, wallClockMs, TOOLS),
                systemPrompt(), taskPrompt(context), clientFor(ref), decisionContract(), null,
                toolContext(context), null);
        AgentResult result = agentRuntime.run(task);
        BookDirectorDecision decision = result instanceof AgentResult.Success success
                ? parseDecision(success.deliverableJson()) : null;
        // A7 真实复跑：工具循环耗尽导演预算（FallbackL1）时无 L1 决策可交；用单轮直答兜底，
        // 避免空决策提交导致消息重投死循环。直答同样遵守严格契约，失败仍抛出。
        if (decision == null && result instanceof AgentResult.FallbackL1) {
            var direct = decideDirect(context, ref);
            if (direct != null) {
                log.info("导演预算耗尽，单轮直答兜底: run={}", context.bookRunId());
                return direct;
            }
        }
        // A3.4 严格映射：契约失败/人工卡点抛出，不被安全网吞成工作流回退；预算型降级无 L1 回调。
        try {
            BookAgentStrictOutcomes.map(result, decision != null, "导演决策交付缺失或格式无效");
        } catch (RuntimeException failure) {
            // 工具循环交付无效（部分兼容端点不支持工具调用）时回退单轮直答：同一模型、同一契约，
            // 黑板以服务端快照文本注入；直答失败仍按原严格失败抛出，不静默切换工作流。
            boolean contractFailure = failure instanceof BookAgentStrictOutcomes.StrictContractException
                    || (failure instanceof BookModelFailure modelFailure
                    && modelFailure.kind() == BookModelFailure.Kind.RESPONSE);
            if (!contractFailure) {
                throw failure;
            }
            var fallback = decideDirect(context, ref);
            if (fallback != null) {
                return correctBasis(fallback, context);
            }
            throw failure;
        }
        return correctBasis(decision, context);
    }

    /**
     * 依据抄写纠正：模型回填的黑板版本与输入指纹二者其一与服务端上下文一致时，
     * 以服务端上下文为准（64 位指纹抄错一位不应使整回合依据过期）；两者皆不符时原样返回，交提交校验判过期。
     */
    static BookDirectorDecision correctBasis(BookDirectorDecision decision, BookCreationDecisionContext context) {
        if (decision == null) {
            return null;
        }
        boolean revisionMatches = decision.expectedBlackboardRevision() == context.blackboardRevision();
        boolean fingerprintMatches = context.inputFingerprint().equals(decision.inputFingerprint());
        if (revisionMatches && fingerprintMatches) {
            return decision;
        }
        if (revisionMatches || fingerprintMatches) {
            return new BookDirectorDecision(decision.action(), decision.targetChapterKey(), decision.targetRange(),
                    decision.candidateRevision(), context.blackboardRevision(), context.inputFingerprint(),
                    decision.payload(), decision.reason(), decision.evidenceIds());
        }
        return decision;
    }

    /** 单轮直答回退：无工具循环，黑板快照随提示注入，要求只输出契约 JSON 对象。 */
    private BookDirectorDecision decideDirect(BookCreationDecisionContext context, ModelRef ref) {
        try {
            String boardJson = "";
            if (blackboards != null) {
                boardJson = JsonUtil.toJson(blackboards.read(context.bookId(), context.bookRunId(),
                        BookBlackboardService.ViewerRole.DIRECTOR,
                        context.nextChapter() == null ? null : context.nextChapter().ordinal()));
            }
            var contract = decisionContract();
            var response = clientFor(ref).prompt()
                    .system(systemPrompt() + "\n【交付格式】只输出一个 JSON 对象，不要输出任何其他文字、解释或 Markdown 围栏。"
                            + "\naction 必须逐字等于枚举值之一（REFINE_CHAPTER/GENERATE_NEXT/REWRITE_CHAPTER/REVIEW_RANGE/"
                            + "PROPOSE_PLAN_CHANGE/ASK_AUTHOR/FINISH），禁止添加后缀、前缀或改写名称。")
                    .user(taskPrompt(context) + "\n【黑板】\n" + boardJson
                            + "\n【决策 JSON 结构】\n" + contract.finishSchema()
                            + "\n" + contract.expectations())
                    .call().chatResponse();
            String text = WriterAgent.extractText(response);
            var decision = parseDecisionLenient(text);
            if (decision == null) {
                log.warn("导演单轮直答解析失败: run={}, response={}", context.bookRunId(),
                        text == null ? "null" : text.substring(0, Math.min(500, text.length())));
            }
            return decision;
        } catch (RuntimeException e) {
            log.warn("导演单轮直答回退失败: run={}, error={}", context.bookRunId(), e.toString());
            return null;
        }
    }

    /** ACTIONVALUE */
    private static final java.util.regex.Pattern ACTION_VALUE =
            java.util.regex.Pattern.compile("\"action\"\\s*:\\s*\"([A-Za-z0-9_]+)\"");

    /** 模型自造动作名（如 GENERATE_NEXT_EARLIEST_PENDING_CHAPTER）归一化为枚举前缀；无法识别时原样返回。 */
    static String normalizeActionValue(String json) {
        var matcher = ACTION_VALUE.matcher(json);
        if (!matcher.find()) {
            return json;
        }
        String raw = matcher.group(1);
        for (var action : BookCreationAction.values()) {
            if (raw.equals(action.name())) {
                return json;
            }
        }
        var candidates = new java.util.ArrayList<>(List.of(BookCreationAction.values()));
        candidates.sort(java.util.Comparator.comparingInt((BookCreationAction a) -> -a.name().length()));
        for (var action : candidates) {
            if (raw.startsWith(action.name())) {
                return matcher.replaceFirst(java.util.regex.Matcher.quoteReplacement(
                        "\"action\":\"" + action.name() + "\""));
            }
        }
        return json;
    }

    /** 容错解析：剥离代码围栏、截取首尾大括号子串、解包 decision/result 嵌套对象。 */
    static BookDirectorDecision parseDecisionLenient(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String cleaned = text.replaceAll("(?s)```(?:json)?\\s*(.*?)\\s*```", "$1").strip();
        var decision = parseDecision(cleaned);
        if (decision != null) {
            return decision;
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        String slice = normalizeActionValue(cleaned.substring(start, end + 1));
        decision = parseDecision(slice);
        if (decision != null) {
            return decision;
        }
        try {
            var root = com.google.gson.JsonParser.parseString(slice).getAsJsonObject();
            for (String key : List.of("decision", "result", "deliverable")) {
                if (root.has(key) && root.get(key).isJsonObject()) {
                    var nested = parseDecision(root.getAsJsonObject(key).toString());
                    if (nested != null) {
                        return nested;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    /** 工具上下文 */
    static Map<String, Object> toolContext(BookCreationDecisionContext context) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("role", "DIRECTOR");
        ctx.put("bookId", context.bookId());
        ctx.put("bookRunId", context.bookRunId());
        // 黑板版本入回执作用域：换版后旧工具回执不复用。
        ctx.put("receiptScope", "bb-" + context.blackboardRevision());
        return ctx;
    }

    /** 解析决策 */
    public static BookDirectorDecision parseDecision(String deliverableJson) {
        if (deliverableJson == null || deliverableJson.isBlank()) {
            return null;
        }
        try {
            BookDirectorDecision decision = JsonUtil.fromJson(deliverableJson, BookDirectorDecision.class);
            return decision == null || decision.action() == null ? null : canonicalize(decision);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 真实模型常给无载荷动作附带说明性 payload / 多余范围或候选字段（A7 复跑暴露）。
     * 在解析边界按动作契约归一化：无载荷动作丢弃 payload；GENERATE_NEXT/FINISH 丢弃范围与候选版本。
     * 服务端校验仍按严格契约执行，不因归一化放宽权限或前置条件。
     */
    static BookDirectorDecision canonicalize(BookDirectorDecision decision) {
        return switch (decision.action()) {
            case GENERATE_NEXT -> new BookDirectorDecision(decision.action(), decision.targetChapterKey(), null, null,
                    decision.expectedBlackboardRevision(), decision.inputFingerprint(), null, decision.reason(),
                    decision.evidenceIds());
            case FINISH -> new BookDirectorDecision(decision.action(), null, decision.targetRange(),
                    decision.candidateRevision(), decision.expectedBlackboardRevision(), decision.inputFingerprint(),
                    null, decision.reason(), decision.evidenceIds());
            case REVIEW_RANGE -> new BookDirectorDecision(decision.action(), decision.targetChapterKey(),
                    decision.targetRange(), decision.candidateRevision(), decision.expectedBlackboardRevision(),
                    decision.inputFingerprint(), null, decision.reason(), decision.evidenceIds());
            default -> decision;
        };
    }

    // ------------------------------------------------------------------
    // 提示词与契约
    // ------------------------------------------------------------------

    /** 系统提示词 */
    static String systemPrompt() {
        return """
                你是整书创作导演 Agent。每个回合只做一个决策：选择下一个整书动作并说明理由。

                【决策原则】
                1. 先调用 blackboard.read 读取任务黑板；需要人物/前文/设定事实时调用 canon.query / summary.get / wiki.get 取证，不得凭空虚构。
                2. 只在动作前置条件满足时选择该动作；服务端会拒绝越权、越界或依据过期的动作。
                3. 每回合只交付一个动作；不直接写正文、不修改正式正典、不指定执行身份或权限。
                4. 可选动作：REFINE_CHAPTER（细化最早待写且未尝试章节的章卡，同一章最多细化一次；章卡已有执行修订时直接 GENERATE_NEXT）、GENERATE_NEXT（生成最早待写章）、
                   REWRITE_CHAPTER（定向重写未采用候选）、REVIEW_RANGE（检查已有候选范围）、
                   PROPOSE_PLAN_CHANGE（提交规划变更）、ASK_AUTHOR（请求作者处理）、FINISH（范围完成）。
                   已确认规划中的完整章卡无需细化，直接 GENERATE_NEXT；细化载荷至少包含 title/objective/plotTurn/storyTime/targetWords 之一。
                5. 信息不足时优先取证或 ASK_AUTHOR，不猜测；不要重复选择未产生进展的动作。
                6. 用 agent_finish 交付决策；expectedBlackboardRevision 与 inputFingerprint 必须原样回填任务材料中的值。
                7. ASK_AUTHOR 载荷契约：{question(必填), message(可选开场说明，≤500 字),
                   options(2–4 项互斥方案，每项 {id, label, description?, recommended?})，allowOther(布尔，默认 true)}。
                   需要作者在互斥方案中选一个时给 2–4 个选项，至多标一个 recommended=true；选项 id 用小写字母/数字/下划线
                   （字母开头，≤32 字符），不得重复且不可为 other。只有确实需要作者自由填写时才省略 options。
                   作者已给出答复时按答复执行，不要就同一问题再次 ASK_AUTHOR。
                """;
    }

    /** 任务提示词 */
    static String taskPrompt(BookCreationDecisionContext context) {
        var progress = context.progress();
        StringBuilder prompt = new StringBuilder();
        prompt.append("【整书任务】作品 ").append(context.bookId()).append("，任务 ").append(context.bookRunId())
                .append("，规划版本 ").append(context.planRevision())
                .append("，目标第 ").append(context.targetRange().start()).append("-")
                .append(context.targetRange().end()).append(" 章。\n");
        prompt.append("【执行策略】模式 ").append(context.policy().executionMode())
                .append("，质量档 ").append(context.policy().mode()).append("。\n");
        prompt.append("【当前进度】phase=").append(progress.phase());
        if (context.nextChapter() != null) {
            prompt.append("，最早待写章=第").append(context.nextChapter().ordinal())
                    .append("章（章键=").append(context.nextChapter().chapterKey())
                    .append("，下次尝试 ").append(context.nextChapter().nextAttempt()).append("）");
        } else {
            prompt.append("，最早待写章=无");
        }
        prompt.append("，全候选有效=").append(progress.allCandidatesValid())
                .append("，连续性齐备=").append(progress.allContinuityReady())
                .append("，未决硬问题=").append(progress.unresolvedHardProblems()).append("。\n");
        if (context.lastAction() != null) {
            prompt.append("【上次动作】").append(context.lastAction().actionId())
                    .append("，状态 ").append(context.lastAction().status());
            if (context.lastAction().executionTaskId() != null) {
                prompt.append("，子任务 ").append(context.lastAction().executionTaskId());
            }
            prompt.append("。\n");
        } else {
            prompt.append("【上次动作】无。\n");
        }
        if (context.authorReply() != null) {
            var reply = context.authorReply();
            prompt.append("【作者答复】请求 ").append(reply.requestId())
                    .append("，类型 ").append(reply.type());
            if (reply.optionId() != null) {
                prompt.append("，选择 optionId=").append(reply.optionId());
                if (reply.optionLabel() != null) {
                    prompt.append("（").append(reply.optionLabel()).append("）");
                }
            } else {
                prompt.append("，选择=无（自由文本或授权裁定）");
            }
            prompt.append("，补充说明=")
                    .append(reply.text() == null || reply.text().isBlank() ? "无" : reply.text())
                    .append("。\n");
            prompt.append("作者已作出选择，按该选择执行相应动作，不要就同一问题再次 ASK_AUTHOR。\n");
        }
        if (context.latestReview() != null) {
            var review = context.latestReview();
            prompt.append("【最近卷末审查】第 ").append(review.startOrdinal()).append("-").append(review.endOrdinal())
                    .append(" 章，状态 ").append(review.status())
                    .append("，阻断级问题 ").append(review.blockingCount())
                    .append("，警告 ").append(review.warningCount())
                    .append("，提示 ").append(review.infoCount()).append("。\n");
        }
        prompt.append("【剩余预算】").append(context.remainingTokens() == null
                ? "未设置硬上限" : context.remainingTokens() + " tokens").append("。\n");
        prompt.append("【决策依据】expectedBlackboardRevision=").append(context.blackboardRevision())
                .append("，inputFingerprint=").append(context.inputFingerprint()).append("。\n");
        prompt.append("\n请先读黑板，再交付一个动作。");
        return prompt.toString();
    }

    /** 决策Contract */
    static DeliverableContract decisionContract() {
        return new DeliverableContract() {
            @Override
            public String finishSchema() {
                return """
                        {"type":"object","properties":{
                          "action":{"type":"string","enum":["REFINE_CHAPTER","GENERATE_NEXT","REWRITE_CHAPTER",
                            "REVIEW_RANGE","PROPOSE_PLAN_CHANGE","ASK_AUTHOR","FINISH"]},
                          "targetChapterKey":{"type":"string","description":"目标章键（GENERATE_NEXT/REFINE/REWRITE 必填）"},
                          "targetRange":{"type":"object","properties":{
                            "start":{"type":"integer"},"end":{"type":"integer"}}},
                          "candidateRevision":{"type":"integer","description":"REWRITE 的目标候选版本"},
                          "expectedBlackboardRevision":{"type":"integer"},
                          "inputFingerprint":{"type":"string"},
                          "payload":{"type":"object","description":"动作载荷（REFINE 章卡补丁 / REWRITE feedback / PROPOSE_PLAN_CHANGE 差异 / ASK_AUTHOR {question, message?, options?:[{id,label,description?,recommended?}], allowOther?}）"},
                          "reason":{"type":"string","description":"简短理由，不写隐式思维链"},
                          "evidenceIds":{"type":"array","items":{"type":"integer"}}
                        },"required":["action","expectedBlackboardRevision","inputFingerprint","reason"]}""";
            }

            @Override
            public String expectations() {
                return "交付一个整书动作：action 必填且为七动作之一；expectedBlackboardRevision 与 "
                        + "inputFingerprint 原样回填任务材料；reason 简短说明依据；targetChapterKey/targetRange/"
                        + "candidateRevision/payload 按动作前置填写。ASK_AUTHOR 的 payload 可给 2–4 个互斥选项"
                        + "（options，至多一个 recommended）与 allowOther。";
            }

            @Override
            public ContractCheck validate(String deliverableJson) {
                BookDirectorDecision decision = parseDecision(deliverableJson);
                if (decision == null) {
                    return ContractCheck.fail("决策不是合法 JSON 或缺少 action");
                }
                if (decision.reason() == null || decision.reason().isBlank()) {
                    return ContractCheck.fail("缺少动作理由");
                }
                if (decision.inputFingerprint() == null
                        || !decision.inputFingerprint().matches("[a-f0-9]{64}")) {
                    return ContractCheck.fail("inputFingerprint 无效");
                }
                if (decision.expectedBlackboardRevision() < 0) {
                    return ContractCheck.fail("expectedBlackboardRevision 无效");
                }
                if (decision.action() == BookCreationAction.REWRITE_CHAPTER
                        && (decision.candidateRevision() == null || decision.candidateRevision() <= 0)) {
                    return ContractCheck.fail("REWRITE_CHAPTER 需要 candidateRevision");
                }
                if (decision.targetRange() != null
                        && (decision.targetRange().start() <= 0
                        || decision.targetRange().end() < decision.targetRange().start())) {
                    return ContractCheck.fail("targetRange 无效");
                }
                return ContractCheck.passed();
            }
        };
    }
}
