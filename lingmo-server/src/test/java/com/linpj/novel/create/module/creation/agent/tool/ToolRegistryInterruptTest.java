package com.linpj.novel.create.module.creation.agent.tool;

import com.linpj.novel.create.module.worldstate.pojo.NovelToolReceipt;
import com.linpj.novel.create.module.worldstate.service.ToolReceiptService;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ToolRegistry 执行运行时（J-7）：专用具名线程池 + 超时失败回执 + 协作式中断传递。
 */
class ToolRegistryInterruptTest {

    private static ToolReceiptService receipts() {
        ToolReceiptService receipts = mock(ToolReceiptService.class);
        when(receipts.hasSucceeded(anyLong(), anyString(), anyString(), anyString())).thenReturn(false);
        when(receipts.record(anyLong(), anyString(), anyString(), anyString(), anyInt(),
                any(), anyBoolean(), anyInt(), anyLong())).thenAnswer(inv -> {
            NovelToolReceipt receipt = new NovelToolReceipt();
            receipt.setId(1L);
            receipt.setResult(inv.getArgument(5));
            receipt.setOk(inv.getArgument(6));
            return receipt;
        });
        return receipts;
    }

    private static AgentTool tool(String name, Supplier<Object> body) {
        return new AgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "test tool";
            }

            @Override
            public String inputSchema() {
                return "{\"type\":\"object\"}";
            }

            @Override
            public Object execute(AgentToolContext context, String argumentsJson) {
                return body.get();
            }
        };
    }

    @Test
    void executesOnDedicatedNamedPool() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(tool("thread.tool", () -> Thread.currentThread().getName()));

        ToolRegistry.ToolExecution execution = registry.execute(
                "thread.tool", "{}", AgentToolContext.of(1L, "T:1", null), receipts());

        assertTrue(execution.ok());
        assertTrue(execution.resultText().startsWith("tool-exec-"), execution.resultText());
    }

    @Test
    void timeoutProducesFailedReceiptAndInterruptsCooperatingTool() {
        ToolRegistry registry = new ToolRegistry();
        AtomicBoolean sawInterrupt = new AtomicBoolean(false);
        AtomicReference<String> threadName = new AtomicReference<>("");
        registry.register(tool("spin.tool", () -> {
            threadName.set(Thread.currentThread().getName());
            long deadline = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
                Thread.onSpinWait();
            }
            sawInterrupt.set(Thread.currentThread().isInterrupted());
            return "should-not-return";
        }));

        ToolRegistry.ToolExecution execution = registry.execute(
                "spin.tool", "{}", AgentToolContext.of(1L, "T:1", null), receipts());

        assertFalse(execution.ok(), "超时落失败回执");
        assertTrue(execution.resultText().contains("超时"), execution.resultText());
        assertTrue(threadName.get().startsWith("tool-exec-"), threadName.get());
        assertTrue(sawInterrupt.get(), "cancel(true) 必须真实传递中断给协作式工具");
    }
}