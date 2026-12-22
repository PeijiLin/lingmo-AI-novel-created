package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.worldstate.entity.NovelToolReceipt;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A3.1 工具真实授权测试：角色白名单、作品/快照作用域、回执换版不复用。
 */
class ToolAuthorizationTest {

    private ToolRegistry registry;
    private ToolReceiptService receipts;

    private final AgentTool readerTool = new AgentTool() {
        @Override
        public String name() {
            return "scope.read";
        }

        @Override
        public String description() {
            return "测试只读工具";
        }

        @Override
        public String inputSchema() {
            return "{\"type\":\"object\"}";
        }

        @Override
        public ToolCapability capability() {
            return ToolCapability.reader("WRITER");
        }

        @Override
        public Object execute(AgentToolContext context, String argumentsJson) {
            return "ok";
        }
    };

    private final AgentTool snapshotTool = new AgentTool() {
        @Override
        public String name() {
            return "snap.read";
        }

        @Override
        public String description() {
            return "测试快照工具";
        }

        @Override
        public String inputSchema() {
            return "{\"type\":\"object\"}";
        }

        @Override
        public ToolCapability capability() {
            return new ToolCapability(Set.of("CRITIC"), true, true, true, true);
        }

        @Override
        public Object execute(AgentToolContext context, String argumentsJson) {
            return "ok";
        }
    };

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry();
        receipts = mock(ToolReceiptService.class);
        registry.register(readerTool);
        registry.register(snapshotTool);
        when(receipts.record(any(), anyString(), anyString(), anyString(), anyInt(), any(),
                anyBoolean(), anyInt(), anyLong())).thenAnswer(invocation -> {
            NovelToolReceipt receipt = new NovelToolReceipt();
            receipt.setId(9L);
            return receipt;
        });
    }

    @Test
    void roleNotAuthorizedIsRejectedWithoutExecution() {
        var result = registry.execute("scope.read", "{}",
                AgentToolContext.of(1L, "WRITING:1", Map.of("role", "CRITIC", "bookId", 1L)), receipts);

        assertFalse(result.ok());
        assertEquals(0, registry.executionCount("scope.read"));
    }

    @Test
    void missingBookScopeIsRejectedForBookBoundTool() {
        var result = registry.execute("scope.read", "{}",
                AgentToolContext.of(1L, "WRITING:1", Map.of("role", "WRITER")), receipts);

        assertFalse(result.ok());
        assertTrue(result.resultText().contains("作品作用域"));
        assertEquals(0, registry.executionCount("scope.read"));
    }

    @Test
    void missingSnapshotScopeIsRejectedForSnapshotTool() {
        var result = registry.execute("snap.read", "{}",
                AgentToolContext.of(1L, "CRITIC:1", Map.of("role", "CRITIC", "bookId", 1L)), receipts);

        assertFalse(result.ok());
        assertTrue(result.resultText().contains("快照作用域"));
        assertEquals(0, registry.executionCount("snap.read"));
    }

    @Test
    void authorizedToolExecutes() {
        var result = registry.execute("scope.read", "{}",
                AgentToolContext.of(1L, "WRITING:1", Map.of("role", "WRITER", "bookId", 1L)), receipts);

        assertTrue(result.ok());
        assertTrue(result.executedNow());
        assertEquals(1, registry.executionCount("scope.read"));
    }

    @Test
    void receiptScopeSeparatesSnapshotVersions() {
        var first = AgentToolContext.of(1L, "CRITIC:1",
                Map.of("role", "CRITIC", "bookId", 1L, "snapshotId", 55L, "receiptScope", "snap-55"));
        assertTrue(registry.execute("snap.read", "{}", first, receipts).executedNow());
        assertEquals(1, registry.executionCount("snap.read"));

        // 同一快照：命中回执，不再执行
        when(receipts.hasSucceeded(eq(1L), eq("CRITIC:1|snap-55"), eq("snap.read"), anyString())).thenReturn(true);
        NovelToolReceipt replay = new NovelToolReceipt();
        replay.setId(77L);
        replay.setResult("ok");
        when(receipts.latest(eq(1L), eq("CRITIC:1|snap-55"), eq("snap.read"), anyString())).thenReturn(replay);
        var replayed = registry.execute("snap.read", "{}", first, receipts);
        assertFalse(replayed.executedNow());
        assertTrue(replayed.ok());
        assertEquals(1, registry.executionCount("snap.read"));

        // 换版：作用域不同不复用旧回执，重新执行
        var second = AgentToolContext.of(1L, "CRITIC:1",
                Map.of("role", "CRITIC", "bookId", 1L, "snapshotId", 56L, "receiptScope", "snap-56"));
        assertTrue(registry.execute("snap.read", "{}", second, receipts).executedNow());
        assertEquals(2, registry.executionCount("snap.read"));
    }

    @Test
    void denialReceiptRecordsReason() {
        registry.execute("scope.read", "{}",
                AgentToolContext.of(1L, "WRITING:1", Map.of("role", "CRITIC", "bookId", 1L)), receipts);

        org.mockito.Mockito.verify(receipts).record(eq(1L), eq("WRITING:1"), eq("denied:scope.read"),
                anyString(), eq(0), contains("无权"), eq(false), eq(0), eq(0L));
    }
}
