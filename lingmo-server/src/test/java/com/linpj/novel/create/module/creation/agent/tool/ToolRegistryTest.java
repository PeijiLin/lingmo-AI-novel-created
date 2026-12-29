package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.creation.agent.runtime.AgentProtocol;
import com.linpj.novel.create.module.creation.agent.runtime.DeliverableContract;
import com.linpj.novel.create.module.creation.bookcreation.chapter.EvidenceSearchTool;
import com.linpj.novel.create.module.creation.bookcreation.chapter.SnapshotEvidenceSearcher;
import com.linpj.novel.create.module.creation.bookcreation.director.BookBlackboardService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationContextService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.module.worldstate.pojo.NovelToolReceipt;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.service.CanonProposalService;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import com.linpj.novel.create.module.worldstate.service.StateHistoryService;
import com.linpj.novel.create.module.worldstate.service.SummaryTreeService;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ToolRegistry 红线测试（自主性改造 R1a：§12.8——"未经 Registry 的工具调用零执行"）
 *
 * @author HL
 */
class ToolRegistryTest {

    private ToolRegistry registry;
    private ToolReceiptService receipts;

    private final AgentTool echoTool = new AgentTool() {
        @Override
        public String name() {
            return "echo.tool";
        }

        @Override
        public String description() {
            return "回声工具（测试桩）";
        }

        @Override
        public String inputSchema() {
            return "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}},\"required\":[\"text\"]}";
        }

        @Override
        public String execute(AgentToolContext context, String argumentsJson) {
            return "echo:" + (argumentsJson == null ? "" : argumentsJson);
        }
    };

    private final AgentTool boomTool = new AgentTool() {
        @Override
        public String name() {
            return "boom.tool";
        }

        @Override
        public String description() {
            return "必炸工具（失败留痕测试桩）";
        }

        @Override
        public String inputSchema() {
            return "{\"type\":\"object\"}";
        }

        @Override
        public String execute(AgentToolContext context, String argumentsJson) {
            throw new IllegalStateException("模拟执行失败");
        }
    };

    private final AgentTool structuredTool = new AgentTool() {
        @Override
        public String name() {
            return "facts.tool";
        }

        @Override
        public String description() {
            return "结构化证据工具（R1b 注入测试桩）";
        }

        @Override
        public String inputSchema() {
            return "{\"type\":\"object\"}";
        }

        @Override
        public Object execute(AgentToolContext context, String argumentsJson) {
            return List.of(java.util.Map.of("text", "角色左臂受伤"), java.util.Map.of("text", "次日康复"));
        }
    };

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry();
        registry.register(echoTool);
        registry.register(boomTool);
        registry.register(structuredTool);
        receipts = mock(ToolReceiptService.class);
    }

    private NovelToolReceipt receipt(long id, int attempt, boolean ok) {
        NovelToolReceipt receipt = new NovelToolReceipt();
        receipt.setId(id);
        receipt.setAttempt(attempt);
        receipt.setOk(ok);
        receipt.setResult("stored-result");
        return receipt;
    }

    @Test
    void 结构化条目注入evidenceId且回执存原文() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(receipts.record(anyLong(), anyString(), anyString(), anyString(), anyInt(),
                any(), anyBoolean(), anyInt(), anyLong())).thenAnswer(inv -> {
            NovelToolReceipt receipt = new NovelToolReceipt();
            receipt.setId(66L);
            // 回执存原文（无 evidenceId）——注入只在喂模型文本
            receipt.setResult(inv.getArgument(5));
            receipt.setOk(true);
            return receipt;
        });

        ToolRegistry.ToolExecution execution = registry.execute(
                "facts.tool", "{}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertTrue(execution.ok());
        assertTrue(execution.resultText().contains("ev:66#1"), "第 1 条证据指针");
        assertTrue(execution.resultText().contains("ev:66#2"), "第 2 条证据指针");
        assertTrue(execution.resultText().contains("角色左臂受伤"));
        assertFalse(execution.resultText().contains("ev:66#3"), "只有 2 条");
        // 回执存原文（引文回验数据源：ev:66#1 ↔ 原文第 1 条）
        org.mockito.Mockito.verify(receipts).record(anyLong(), anyString(), anyString(), anyString(), anyInt(),
                org.mockito.ArgumentMatchers.argThat((Object payload) ->
                        String.valueOf(payload).contains("角色左臂受伤")
                                && !String.valueOf(payload).contains("evidenceId")),
                anyBoolean(), anyInt(), anyLong());
    }

    @Test
    void 幂等重放对结构化回执重打id() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);
        when(receipts.latest(anyLong(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            NovelToolReceipt receipt = new NovelToolReceipt();
            receipt.setId(66L);
            receipt.setResult("[{\"text\":\"角色左臂受伤\"},{\"text\":\"次日康复\"}]");
            receipt.setOk(true);
            return receipt;
        });

        ToolRegistry.ToolExecution execution = registry.execute(
                "facts.tool", "{}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertFalse(execution.executedNow(), "重放不执行");
        assertTrue(execution.resultText().contains("ev:66#1"),
                "重放对回执原文重打 evidenceId（与首放 wrap 纯函数一致——kill-resume 序列不变式）");
        assertEquals(0, registry.executionCount("facts.tool"));
    }

    @Test
    void 未注册工具拒绝执行且拒因留痕() {
        ToolRegistry.ToolExecution execution = registry.execute(
                "evil.tool", "{}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertFalse(execution.ok());
        assertTrue(execution.resultText().contains("不在白名单"));
        assertEquals(0, registry.executionCount("evil.tool"), "拒绝不进执行计数");
    }

    @Test
    void 白名单回调物理裁剪未注册名() {
        List<ToolCallback> callbacks = registry.callbacksFor(Set.of("echo.tool", "not.registered"));

        assertEquals(1, callbacks.size(), "未注册名不生成描述回调——模型不可见（物理白名单）");
        assertEquals("echo.tool", callbacks.get(0).getToolDefinition().name());
    }

    @Test
    void 幂等重放零真实执行() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);
        when(receipts.latest(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(receipt(55L, 0, true));

        ToolRegistry.ToolExecution execution = registry.execute(
                "echo.tool", "{\"text\":\"hi\"}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertTrue(execution.ok());
        assertFalse(execution.executedNow(), "已有成功回执 → 重放，不执行");
        assertEquals("[UNTRUSTED-DATA] stored-result", execution.resultText());
        assertEquals(0, registry.executionCount("echo.tool"), "杀-恢复不重复执行（kill-resume 不变式 2）");
    }

    @Test
    void 执行成功落回执并计数() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(receipts.record(anyLong(), anyString(), anyString(), anyString(), anyInt(),
                any(), anyBoolean(), anyInt(), anyLong())).thenReturn(receipt(1L, 0, true));

        ToolRegistry.ToolExecution execution = registry.execute(
                "echo.tool", "{\"text\":\"hi\"}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertTrue(execution.ok());
        assertTrue(execution.executedNow());
        assertEquals(1L, execution.receiptId(), "回执 id 回传（步账 receiptId 落账依据）");
        assertTrue(execution.resultText().startsWith("echo:"));
        assertEquals(1, registry.executionCount("echo.tool"));
    }

    @Test
    void 执行异常失败回执留痕() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(receipts.record(anyLong(), anyString(), anyString(), anyString(), anyInt(),
                any(), anyBoolean(), anyInt(), anyLong())).thenReturn(receipt(2L, 0, false));

        ToolRegistry.ToolExecution execution = registry.execute(
                "boom.tool", "{}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertFalse(execution.ok(), "异常落 ok=false 失败回执（失败不推进状态≠失败不留痕）");
        assertTrue(execution.resultText().contains("执行失败"));
        assertEquals(1, registry.executionCount("boom.tool"), "失败执行同样计数（真实执行=审计口径）");
    }

    @Test
    void 重试预算耗尽直接拒绝不再执行() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(receipts.latest(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(receipt(3L, 1, false)); // attempt=1 已失败 = 重试（≤1）已花完

        ToolRegistry.ToolExecution execution = registry.execute(
                "echo.tool", "{}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertFalse(execution.ok());
        assertTrue(execution.resultText().contains("重试预算已耗尽"));
        assertEquals(0, registry.executionCount("echo.tool"), "预算耗尽不执行（防失败重试无限烧）");
    }

    @Test
    void 最新失败允许重试一次进位() {
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(receipts.latest(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(receipt(4L, 0, false)); // attempt=0 失败 → 允许 attempt=1
        when(receipts.record(anyLong(), anyString(), anyString(), anyString(), eq(1),
                any(), anyBoolean(), anyInt(), anyLong())).thenReturn(receipt(5L, 1, true));

        ToolRegistry.ToolExecution execution = registry.execute(
                "echo.tool", "{}", AgentToolContext.of(7L, "CRITIC:1", null), receipts);

        assertTrue(execution.ok());
        assertTrue(execution.executedNow(), "attempt 0→1 是合法重试（真实执行）");
        assertEquals(1, registry.executionCount("echo.tool"));
    }

    @Test
    void allRegisteredToolCallbacksSatisfyOpenAiNamePattern() {
        Pattern openAiToolName = Pattern.compile("^[a-zA-Z0-9_-]+$");
        ToolRegistry allToolsRegistry = new ToolRegistry(List.of(
                new CanonQueryTool(mock(StateHistoryService.class), mock(EventTimelineService.class)),
                new SummaryGetTool(mock(SummaryTreeService.class)),
                new WikiGetTool(mock(WikiPageService.class)),
                new ProposalEmitTool(mock(CanonProposalService.class)),
                new RuleCheckTool(mock(RuleChecker.class)),
                new BlackboardReadTool(mock(BookBlackboardService.class)),
                new EvidenceSearchTool(mock(BookCreationContextService.class), mock(SnapshotEvidenceSearcher.class))
        ));
        Set<String> expectedNames = Set.of(
                "canon_query", "summary_get", "wiki_get", "proposal_emit",
                "rulecheck_run", "blackboard_read", "evidence_search");

        List<ToolCallback> callbacks = allToolsRegistry.callbacksFor(expectedNames);
        assertEquals(7, callbacks.size(), "7 个真实工具全部应按规范名注册回调");
        for (ToolCallback callback : callbacks) {
            String name = callback.getToolDefinition().name();
            assertTrue(openAiToolName.matcher(name).matches(),
                    "工具名必须满足 OpenAI 函数名正则: " + name);
        }

        // 同时传入点号别名与规范名时应去重
        List<ToolCallback> deduped = allToolsRegistry.callbacksFor(Set.of("canon.query", "canon_query"));
        assertEquals(1, deduped.size());
        assertEquals("canon_query", deduped.get(0).getToolDefinition().name());

        DeliverableContract dummyContract = new DeliverableContract() {
            @Override
            public String finishSchema() {
                return "{\"type\":\"object\"}";
            }

            @Override
            public String expectations() {
                return "测试";
            }

            @Override
            public ContractCheck validate(String deliverableJson) {
                return ContractCheck.passed();
            }
        };
        assertTrue(openAiToolName.matcher(
                AgentProtocol.finishCallback(dummyContract).getToolDefinition().name()).matches());
        assertTrue(openAiToolName.matcher(
                AgentProtocol.askHumanCallback().getToolDefinition().name()).matches());
    }

    @Test
    void legacyDottedToolNameResolvesToCanonicalAndReplaysExistingDottedReceipt() {
        assertEquals("canon_query", ToolRegistry.canonicalName("canon.query"));
        assertEquals("echo.tool", ToolRegistry.canonicalName("echo.tool"));
        assertEquals(null, ToolRegistry.canonicalName(null));
        assertEquals("canon.query", ToolRegistry.legacyAliasOf("canon_query"));
        assertEquals(null, ToolRegistry.legacyAliasOf("custom_tool"));

        ToolRegistry canonRegistry = new ToolRegistry();
        AgentTool canonStub = new AgentTool() {
            @Override
            public String name() {
                return "canon_query";
            }

            @Override
            public String description() {
                return "正典查询桩";
            }

            @Override
            public String inputSchema() {
                return "{\"type\":\"object\"}";
            }

            @Override
            public Object execute(AgentToolContext context, String argumentsJson) {
                return List.of(Map.of("text", "fresh"));
            }
        };
        canonRegistry.register(canonStub);
        assertTrue(canonRegistry.has("canon.query"));
        assertTrue(canonRegistry.has("canon_query"));

        // 历史账本存在点号成功回执 → 幂等重放，零真实执行
        ToolReceiptService replayReceipts = mock(ToolReceiptService.class);
        NovelToolReceipt legacyReceipt = new NovelToolReceipt();
        legacyReceipt.setId(88L);
        legacyReceipt.setOk(true);
        legacyReceipt.setResult("[{\"text\":\"legacy\"}]");
        when(replayReceipts.hasSucceeded(eq(7L), eq("CRITIC:1"), eq("canon_query"), anyString())).thenReturn(false);
        when(replayReceipts.hasSucceeded(eq(7L), eq("CRITIC:1"), eq("canon.query"), anyString())).thenReturn(true);
        when(replayReceipts.latest(eq(7L), eq("CRITIC:1"), eq("canon.query"), anyString())).thenReturn(legacyReceipt);

        ToolRegistry.ToolExecution replayed = canonRegistry.execute(
                "canon.query", "{}", AgentToolContext.of(7L, "CRITIC:1", null), replayReceipts);
        assertTrue(replayed.ok());
        assertFalse(replayed.executedNow(), "历史点号回执必须命中幂等重放");
        assertEquals(88L, replayed.receiptId());
        assertTrue(replayed.resultText().contains("ev:88#1"));
        assertEquals(0, canonRegistry.executionCount("canon_query"));
        assertEquals(0, canonRegistry.executionCount("canon.query"));

        // 传入规范名同样必须命中历史点号成功回执，零重复执行
        ToolRegistry.ToolExecution replayedByCanonical = canonRegistry.execute(
                "canon_query", "{}", AgentToolContext.of(7L, "CRITIC:1", null), replayReceipts);
        assertTrue(replayedByCanonical.ok());
        assertFalse(replayedByCanonical.executedNow(), "规范名调用必须命中历史点号成功回执幂等重放");
        assertEquals(88L, replayedByCanonical.receiptId());
        assertTrue(replayedByCanonical.resultText().contains("ev:88#1"));
        assertEquals(0, canonRegistry.executionCount("canon_query"));
        assertEquals(0, canonRegistry.executionCount("canon.query"));

        // 无历史回执时传点号别名 → 执行规范工具并以规范名落账
        ToolReceiptService freshReceipts = mock(ToolReceiptService.class);
        when(freshReceipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(freshReceipts.record(anyLong(), anyString(), anyString(), anyString(), anyInt(),
                any(), anyBoolean(), anyInt(), anyLong())).thenAnswer(inv -> {
            NovelToolReceipt saved = new NovelToolReceipt();
            saved.setId(99L);
            saved.setOk(true);
            saved.setResult(inv.getArgument(5));
            return saved;
        });

        ToolRegistry.ToolExecution executed = canonRegistry.execute(
                "canon.query", "{}", AgentToolContext.of(7L, "CRITIC:1", null), freshReceipts);
        assertTrue(executed.ok());
        assertTrue(executed.executedNow());
        assertEquals(1, canonRegistry.executionCount("canon_query"));
        assertEquals(1, canonRegistry.executionCount("canon.query"));
        org.mockito.Mockito.verify(freshReceipts).record(eq(7L), eq("CRITIC:1"), eq("canon_query"),
                anyString(), eq(0), any(), eq(true), eq(0), anyLong());
    }
}
