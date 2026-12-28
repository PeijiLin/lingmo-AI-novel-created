package com.linpj.novel.create.module.creation.bookcreation.model;

import org.springframework.ai.chat.model.ChatResponse;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Captures the provider's usage even when validating its response subsequently fails. */
public final class BookModelUsage {
    /** CURRENT */
    private static final ThreadLocal<Capture> CURRENT = new ThreadLocal<>();

    private BookModelUsage() {}

    /** 令牌记录类 */
    public record Tokens(Long input, Long output, long total) {}

    /**
     * 整书执行的工具绑定（A3.4）：与预算捕获同线程同生命周期。
     * 网关的 toolContext 据此注入快照身份（bookRunId/chapterKey/fingerprint/planId/snapshotId/receiptScope），
     * evidence.search 等快照工具据此越权校验与回执隔离。
     */
    public record Binding(long bookRunId, long planId, String chapterKey, long snapshotId, String fingerprint) {}

    /** Capture类 */
    public static final class Capture {
        /** 令牌 */
        private final AtomicReference<Tokens> tokens = new AtomicReference<>();
        /** 绑定 */
        private final AtomicReference<Binding> binding = new AtomicReference<>();

        /** A3.4：整书调用链进入网关前由执行器登记快照绑定（单次整体写入） */
        public void bind(Binding value) {
            binding.set(value);
        }

        public Binding binding() {
            return binding.get();
        }

        /** 观察 */
        public void observe(ChatResponse response) {
            var usage = response == null ? null : response.getMetadata().getUsage();
            if (usage != null && usage.getTotalTokens() != null && usage.getTotalTokens() > 0) {
                tokens.set(new Tokens(number(usage.getPromptTokens()), number(usage.getCompletionTokens()),
                        usage.getTotalTokens()));
            }
        }

        /** 数量 */
        private static Long number(Integer amount) {
            return amount == null || amount < 0 ? null : amount.longValue();
        }

        Tokens tokens() {
            return tokens.get();
        }
    }

    /** 当前 */
    public static Capture current() {
        return CURRENT.get();
    }

    /**
     * 进入捕获作用域。嵌套调用（网关内层模型调用再包一层）恢复外层作用域；
     * 内层 Capture 未显式 bind 时继承外层绑定——worker 只需在最外层绑定一次。
     */
    public static <T> T capture(Capture capture, Supplier<T> action) {
        Capture outer = CURRENT.get();
        if (outer != null && capture.binding() == null) {
            capture.bind(outer.binding());
        }
        CURRENT.set(capture);
        try {
            return action.get();
        } finally {
            CURRENT.set(outer);
        }
    }
}
