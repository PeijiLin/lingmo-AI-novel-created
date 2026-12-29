package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.creation.bookcreation.chapter.EvidenceSearchTool;
import com.linpj.novel.create.module.worldstate.pojo.NovelToolReceipt;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.stereotype.Service;
import jakarta.annotation.PreDestroy;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 工具注册表与唯一执行通道（自主性改造 R1a：§12.8 Registry 红线）
 *
 * <p>红线四条：
 * <ol>
 *   <li><b>唯一执行通道</b>：AgentRuntime 只经本类 execute 执行工具；
 *       ChatClient 注册的 ToolCallback 只承担描述（callback.call 永不触发——
 *       internalToolExecutionEnabled(false)），测试以 executionCount 断言；</li>
 *   <li><b>白名单物理裁剪</b>：不存在/未白名单工具不执行，但记拒绝回执（留痕）
 *       + 拒因 ToolResponse 喂回（模型可纠错）；</li>
 *   <li><b>幂等重放</b>：同 (run, node, tool, argsHash, attempt) 已有成功回执直接复用
 *       （kill-resume 不重复执行/计费）；最新 attempt 失败才允许 attempt+1
 *       （工具契约"重试≤1"由账本推导，R0 设计）；</li>
 *   <li><b>失败留痕</b>：执行异常落 ok=false 回执（失败不推进状态 ≠ 失败不留痕）。</li>
 * </ol>
 *
 * <p>回执 result 一律为不可信数据区标记下的事实材料：只进 ToolResponse 文本与回执表，
 * 任何工具均无正典写通道（读范围≠写授权）。
 *
 * @author HL
 */
@Service
public class ToolRegistry {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);

    /** 工具执行硬超时（毫秒）——正典查询应远低于此值，超时视为失败回执 */
    private static final long EXECUTION_TIMEOUT_MS = 10_000L;

    /** 工具执行专用池大小：与公共 ForkJoinPool 隔离，避免阻塞 IO 污染公共池（J-7） */
    private static final int TOOL_POOL_SIZE = 4;

    /** 历史点号工具名 → OpenAI 合规下划线规范名 */
    private static final Map<String, String> LEGACY_TO_CANONICAL = Map.of(
            "canon.query", CanonQueryTool.NAME,
            "summary.get", SummaryGetTool.NAME,
            "wiki.get", WikiGetTool.NAME,
            "proposal.emit", ProposalEmitTool.NAME,
            "rulecheck.run", RuleCheckTool.NAME,
            "blackboard.read", BlackboardReadTool.NAME,
            "evidence.search", EvidenceSearchTool.NAME
    );

    /** OpenAI 合规下划线规范名 → 历史点号别名（幂等回查旧回执账本） */
    private static final Map<String, String> CANONICAL_TO_LEGACY = Map.of(
            CanonQueryTool.NAME, "canon.query",
            SummaryGetTool.NAME, "summary.get",
            WikiGetTool.NAME, "wiki.get",
            ProposalEmitTool.NAME, "proposal.emit",
            RuleCheckTool.NAME, "rulecheck.run",
            BlackboardReadTool.NAME, "blackboard.read",
            EvidenceSearchTool.NAME, "evidence.search"
    );

    /** Atomic整数类 */
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    /** 专用小池 + 具名守护线程；池随 bean 生命周期关闭 */
    private final ExecutorService toolExecutor = Executors.newFixedThreadPool(TOOL_POOL_SIZE, r -> {
        Thread thread = new Thread(r, "tool-exec-" + THREAD_SEQ.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    /** shutdown工具执行器 */
    @PreDestroy
    public void shutdownToolExecutor() {
        toolExecutor.shutdownNow();
    }

    /** 工具映射 */
    private final Map<String, AgentTool> tools = new ConcurrentHashMap<>();
    /** 真实执行计数（幂等重放/拒绝不计）——红线测试断言依据 */
    private final Map<String, AtomicInteger> executionCounts = new ConcurrentHashMap<>();

    /** Spring 装配：所有 AgentTool bean（@Component 工具）自动注册 */
    @org.springframework.beans.factory.annotation.Autowired
    public ToolRegistry(List<AgentTool> registeredTools) {
        if (registeredTools != null) {
            registeredTools.forEach(this::register);
        }
    }

    /** 手工装配（测试用） */
    public ToolRegistry() {
    }

    /** 归一化历史点号工具名为 OpenAI 合规下划线规范名（未收录名原样返回，null 安全） */
    public static String canonicalName(String rawName) {
        if (rawName == null) {
            return null;
        }
        return LEGACY_TO_CANONICAL.getOrDefault(rawName, rawName);
    }

    /** 返回规范名对应的历史点号别名；无别名时返回 null（null 安全） */
    public static String legacyAliasOf(String canonicalName) {
        if (canonicalName == null) {
            return null;
        }
        return CANONICAL_TO_LEGACY.get(canonicalName);
    }

    /** 注册 */
    public void register(AgentTool tool) {
        if (tool == null || tool.name() == null || tool.name().isBlank()) {
            return;
        }
        tools.put(canonicalName(tool.name()), tool);
    }

    /** 判断是否拥有 */
    public boolean has(String name) {
        return name != null && tools.containsKey(canonicalName(name));
    }

    /**
     * 为白名单生成 ChatClient 描述注册件（占位函数体永不被调——执行权归本类）。
     * 未注册名悄然忽略（模型不可见 = 物理白名单）。
     */
    public List<ToolCallback> callbacksFor(Set<String> whitelist) {
        List<ToolCallback> callbacks = new ArrayList<>();
        if (whitelist == null) {
            return callbacks;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String name : whitelist) {
            String canonical = canonicalName(name);
            if (canonical == null || !seen.add(canonical)) {
                continue;
            }
            AgentTool tool = tools.get(canonical);
            if (tool == null) {
                continue;
            }
            // 占位函数体永不被调（执行权归本类）；inputType 必填是 Spring AI 构建器约束，
            // String.class + 自定义 inputSchema：schema 生效、类型仅占位
            callbacks.add(FunctionToolCallback.builder(tool.name(), (String args) -> "unused: execution-via-registry")
                    .description(tool.description())
                    .inputType(String.class)
                    .inputSchema(tool.inputSchema())
                    .build());
        }
        return callbacks;
    }

    /**
     * 唯一执行入口。
     *
     * @return 执行结果（含回执 id/成功性/结果文本/是否本真实执行；拒绝/超时/异常均带 ok=false）
     */
    public ToolExecution execute(String toolName, String argumentsJson,
                                 AgentToolContext context, ToolReceiptService receiptService) {
        String canonical = canonicalName(toolName);
        String legacyAlias = legacyAliasOf(canonical);
        AgentTool.AgentContext agentContext = context.toAgentContext();
        String argsHash = sha256(argumentsJson == null ? "" : argumentsJson);
        // A3.1：快照/黑板换版时回执不能复用——作用域并入回执节点键（旧调用无 receiptScope 不变）
        String receiptNode = receiptNode(context);

        // ---- 白名单拒绝（未注册工具：拒绝留痕 + 拒因回喂，不执行） ----
        if (!has(canonical)) {
            NovelToolReceipt receipt = null;
            try {
                receipt = receiptService.record(context.runId(), receiptNode,
                        "rejected:" + canonical, argsHash, 0,
                        "工具不在白名单：" + canonical, false, 0, 0);
            } catch (Exception e) {
                log.warn("拒绝回执落账失败（拒因直接回喂）: tool={}, error={}", canonical, e.getMessage());
            }
            log.info("拒绝未授权工具调用: run={}, node={}, tool={}",
                    context.runId(), context.nodeId(), canonical);
            return new ToolExecution(receipt == null ? null : receipt.getId(), false,
                    "拒绝执行：工具 " + canonical + " 不在白名单", false);
        }

        // ---- A3.1 授权：角色白名单 + 作品/快照作用域（执行与回执重放前同校验） ----
        ToolAccessPolicy.Decision access = ToolAccessPolicy.check(tools.get(canonical), agentContext);
        if (!access.allowed()) {
            NovelToolReceipt receipt = null;
            try {
                receipt = receiptService.record(context.runId(), receiptNode,
                        "denied:" + canonical, argsHash, 0,
                        "拒绝执行：" + access.reason(), false, 0, 0);
            } catch (Exception e) {
                log.warn("授权拒绝回执落账失败（拒因直接回喂）: tool={}, error={}", canonical, e.getMessage());
            }
            log.info("授权拒绝工具调用: run={}, node={}, tool={}, reason={}",
                    context.runId(), context.nodeId(), canonical, access.reason());
            return new ToolExecution(receipt == null ? null : receipt.getId(), false,
                    "拒绝执行：" + access.reason(), false);
        }

        // ---- 幂等重放：先查规范名成功回执，未命中且存在历史点号别名时回查旧账本；
        //      结构化回执重打 evidenceId（回执存原文，模型文本带 id——纯函数保序列一致） ----
        try {
            String replayTool = null;
            if (receiptService.hasSucceeded(context.runId(), receiptNode, canonical, argsHash)) {
                replayTool = canonical;
            } else if (legacyAlias != null
                    && receiptService.hasSucceeded(context.runId(), receiptNode, legacyAlias, argsHash)) {
                replayTool = legacyAlias;
            }
            if (replayTool != null) {
                NovelToolReceipt latest = receiptService.latest(
                        context.runId(), receiptNode, replayTool, argsHash);
                log.debug("工具回执幂等重放: run={}, tool={}, receiptTool={}, receipt={}",
                        context.runId(), canonical, replayTool, latest == null ? null : latest.getId());
                String replayText = latest == null ? "（回执缺失）"
                        : EvidenceCodec.rewrap(latest.getId(), String.valueOf(latest.getResult()));
                return new ToolExecution(latest == null ? null : latest.getId(), true,
                        replayText, false);
            }
        } catch (Exception e) {
            log.warn("幂等预检故障（按未执行处理，走真实执行）: tool={}, error={}", canonical, e.getMessage());
        }

        // ---- attempt 推导：最新 attempt 失败才允许 +1（依赖 R0 回执账本） ----
        int attempt = 0;
        try {
            NovelToolReceipt latest = receiptService.latest(
                    context.runId(), receiptNode, canonical, argsHash);
            if (latest != null && !Boolean.TRUE.equals(latest.getOk())) {
                attempt = (latest.getAttempt() == null ? 0 : latest.getAttempt()) + 1;
                if (attempt > 1) {
                    // 重试预算（≤1）已耗尽：直接失败回执，不再执行
                    NovelToolReceipt exhausted = receiptService.record(context.runId(), receiptNode,
                            canonical, argsHash, latest.getAttempt() == null ? 1 : latest.getAttempt(),
                            "重试预算已耗尽（上次执行失败）", false, 0, 0);
                    return new ToolExecution(exhausted == null ? null : exhausted.getId(), false,
                            "工具执行失败（重试预算已耗尽）", false);
                }
            }
        } catch (Exception e) {
            // 预检故障按 attempt=0 执行（宁可重做不误拒绝——record 的唯一键幂等兜底竞态）
            attempt = 0;
        }

        // ---- 真实执行（超时硬上限；异常/超时落失败回执）；
        //      结构化条目：回执存原文 → 注入 evidenceId 喂模型（引文协议 R1b） ----
        AgentTool tool = tools.get(canonical);
        long startAt = System.currentTimeMillis();
        Object rawResult;
        boolean ok = true;
        try {
            rawResult = timedExecute(tool, agentContext, argumentsJson);
            if (rawResult == null || (rawResult instanceof String s && s.isBlank())) {
                rawResult = "（空结果）";
            }
        } catch (Exception e) {
            ok = false;
            rawResult = "工具执行失败：" + e.getMessage();
            log.warn("工具执行失败（落失败回执）: run={}, tool={}, error={}",
                    context.runId(), canonical, e.getMessage());
        }
        long costMs = System.currentTimeMillis() - startAt;
        String receiptPayload = rawResult instanceof List list
                ? JsonUtil.toJson(list)
                : String.valueOf(rawResult);
        Long receiptId = null;
        try {
            NovelToolReceipt receipt = receiptService.record(context.runId(), receiptNode,
                    canonical, argsHash, attempt, receiptPayload, ok, 0, costMs);
            receiptId = receipt == null ? null : receipt.getId();
        } catch (Exception e) {
            log.warn("回执落账失败（结果仍回喂模型，审计缺失由步账兜底）: tool={}, error={}",
                    canonical, e.getMessage());
        }
        String resultText = rawResult instanceof List && receiptId != null
                ? EvidenceCodec.wrap(receiptId, rawResult)
                : receiptPayload;
        executionCounts.computeIfAbsent(canonical, k -> new AtomicInteger()).incrementAndGet();
        return new ToolExecution(receiptId, ok, resultText, true);
    }

    /** 回执节点键：节点身份 + 可选作用域（快照/黑板版本），换版不复用旧回执 */
    private static String receiptNode(AgentToolContext context) {
        AgentTool.AgentContext agentContext = context.toAgentContext();
        Object scope = agentContext.get("receiptScope");
        String base = context.nodeId() == null ? "" : context.nodeId();
        return scope == null || String.valueOf(scope).isBlank() ? base : base + "|" + scope;
    }

    /** 执行并施加墙钟硬上限（守护线程实现：正典只读工具不应超时，超过即失败回执） */
    private Object timedExecute(AgentTool tool, AgentTool.AgentContext context, String argumentsJson)
            throws Exception {
        // 用 ExecutorService.submit（FutureTask）：Future.cancel(true) 会真实 interrupt 运行线程；
        // CompletableFuture.cancel(true) 不会打断运行中的任务（JDK 语义）——J-7 真中断依据
        java.util.concurrent.Future<Object> future = toolExecutor.submit(() -> {
            try {
                return tool.execute(new AgentToolContext(context.runId(), context.nodeId(),
                        context.data()), argumentsJson);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        try {
            return future.get(EXECUTION_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            throw new IllegalStateException("工具执行超时（>" + EXECUTION_TIMEOUT_MS + "ms）");
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IllegalStateException(cause.getMessage() == null ? cause.toString() : cause.getMessage(), cause);
        }
    }

    /** 真实执行计数（含失败执行；幂等重放/白名单拒绝不计）——测试红线断言依据 */
    public int executionCount(String toolName) {
        if (toolName == null) {
            return 0;
        }
        AtomicInteger counter = executionCounts.get(canonicalName(toolName));
        return counter == null ? 0 : counter.get();
    }

    /** 参数内容哈希（SHA-256；回执内容寻址键） */
    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((text == null ? "" : text).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            // 退化为稳定字符串键（哈希故障不应阻断工具执行）
            return "fallback:" + (text == null ? "" : text).hashCode();
        }
    }

    /** 工具执行结果（receiptId：落账成功才有） */
    public record ToolExecution(Long receiptId, boolean ok, String resultText, boolean executedNow) {
    }

    /** 工具注册启动日志辅助（Spring 装配后打印可用面） */
    public String describeTools() {
        return JsonUtil.toJson(Map.of("tools", tools.keySet()));
    }
}
