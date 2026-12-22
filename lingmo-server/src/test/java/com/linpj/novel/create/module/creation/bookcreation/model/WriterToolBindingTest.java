package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.module.creation.agent.WriterL2Gateway;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.linpj.novel.create.module.creation.bookcreation.chapter.EvidenceSearchTool;

/**
 * A3.4 工具绑定注入测试：整书上下文存在时 toolContext 携带快照绑定与回执作用域，
 * evidence.search 进入白名单；单章路径不注入、白名单不变。
 *
 * applyBookBinding/writerTools 的真实读取点在模型调用线程内（BookModelUsage.capture 作用域），
 * 测试同样在作用域内断言，作用域外验证清除语义。
 */
class WriterToolBindingTest {

    private static final String CHAPTER_KEY = "e617bd30-b890-4937-9d8f-03a6ee051fc8";

    /** 在整书绑定作用域内运行断言 */
    private static void withBinding(long snapshotId, Runnable assertions) {
        var capture = new BookModelUsage.Capture();
        capture.bind(new BookModelUsage.Binding(31L, 21L, CHAPTER_KEY, snapshotId, "fingerprint-1"));
        BookModelUsage.capture(capture, (java.util.function.Supplier<Object>) () -> {
            assertions.run();
            return null;
        });
    }

    /** 在无绑定作用域内运行断言（单章路径形态） */
    private static void withoutBinding(Runnable assertions) {
        BookModelUsage.capture(new BookModelUsage.Capture(), (java.util.function.Supplier<Object>) () -> {
            assertions.run();
            return null;
        });
    }

    @Test
    void bookBindingInjectsSnapshotIdentityAndReceiptScope() {
        withBinding(55L, () -> {
            var ctx = new HashMap<String, Object>();
            WriterL2Gateway.applyBookBinding(ctx);

            assertEquals(31L, ctx.get("bookRunId"));
            assertEquals(21L, ctx.get("planId"));
            assertEquals(CHAPTER_KEY, ctx.get("chapterKey"));
            assertEquals(55L, ctx.get("snapshotId"));
            assertEquals("fingerprint-1", ctx.get("fingerprint"));
            assertEquals("snap-55", ctx.get("receiptScope"), "换快照后回执键随之变化");
        });
    }

    @Test
    void noBookBindingLeavesContextUntouched() {
        withoutBinding(() -> {
            var ctx = new HashMap<String, Object>();
            ctx.put("role", "WRITER");
            WriterL2Gateway.applyBookBinding(ctx);

            assertFalse(ctx.containsKey("bookRunId"));
            assertFalse(ctx.containsKey("receiptScope"));
            assertEquals("WRITER", ctx.get("role"));
        });
    }

    @Test
    void evidenceSearchOnlyWhitelistedUnderBookBinding() {
        withoutBinding(() -> {
            assertFalse(WriterL2Gateway.writerTools().contains("evidence.search"), "单章路径不开放快照检索");
            assertFalse(WriterL2Gateway.readerTools().contains("evidence.search"));
        });
        withBinding(55L, () -> {
            assertTrue(WriterL2Gateway.writerTools().contains(EvidenceSearchTool.NAME));
            assertTrue(WriterL2Gateway.readerTools().contains(EvidenceSearchTool.NAME));
            assertTrue(WriterL2Gateway.readerToolsWithRuleCheck().contains("rulecheck.run"));
            // 基础工具不因绑定丢失
            assertTrue(WriterL2Gateway.writerTools().contains("canon.query"));
            assertTrue(WriterL2Gateway.readerTools().contains("wiki.get"));
        });
    }

    @Test
    void bindingClearedAfterScopeExits() {
        withBinding(55L, () -> { });
        // 作用域退出后无绑定（无外层时 finally 置 null 语义）
        withoutBinding(() -> assertNull(BookModelUsage.current().binding()));
    }

    @Test
    void nestedCaptureInheritsOuterBinding() {
        AtomicReference<BookModelUsage.Binding> seen = new AtomicReference<>();
        withBinding(77L, () -> withoutBinding(() ->
                // 嵌套 capture（BookModelCalls 内层模型调用）继承外层绑定——
                // worker 最外层绑定一次，网关在任意层都能读到快照身份
                seen.set(BookModelUsage.current().binding())));
        assertEquals(77L, seen.get() == null ? -1 : seen.get().snapshotId(), "嵌套 capture 继承外层绑定");
    }

    @Test
    void bindingRecordCarriesStableFields() {
        var binding = new BookModelUsage.Binding(31L, 21L, "k", 55L, "fp");
        assertEquals(31L, binding.bookRunId());
        assertEquals(21L, binding.planId());
        assertEquals(55L, binding.snapshotId());
        assertEquals("fp", binding.fingerprint());
        Map<String, Object> empty = Map.of();
        assertTrue(empty.isEmpty());
    }
}
