package com.linpj.novel.create.module.creation.bookcreation.model;

import org.springframework.ai.chat.model.ChatResponse;

import java.util.concurrent.atomic.AtomicBoolean;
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

        /** 观察：按阻塞步/单次独立响应原子累加至当前 Capture */
        public void observe(ChatResponse response) {
            Tokens delta = extractTokens(response);
            if (delta != null) {
                accumulate(delta);
            }
        }

        /** 开启单次流式调用的记账句柄：流内覆盖末次 usage，终结时一次性累加进当前 Capture */
        public StreamTracker beginStream() {
            return new StreamTracker(this);
        }

        private void accumulate(Tokens delta) {
            tokens.accumulateAndGet(delta, Capture::add);
        }

        private static Tokens extractTokens(ChatResponse response) {
            if (response == null || response.getMetadata() == null) {
                return null;
            }
            var usage = response.getMetadata().getUsage();
            if (usage == null || usage.getTotalTokens() == null || usage.getTotalTokens() <= 0) {
                return null;
            }
            return new Tokens(number(usage.getPromptTokens()), number(usage.getCompletionTokens()),
                    usage.getTotalTokens());
        }

        private static Tokens add(Tokens current, Tokens delta) {
            if (current == null) {
                return delta;
            }
            if (delta == null) {
                return current;
            }
            return new Tokens(
                    sumNullable(current.input(), delta.input()),
                    sumNullable(current.output(), delta.output()),
                    current.total() + delta.total());
        }

        private static Long sumNullable(Long a, Long b) {
            if (a == null) {
                return b;
            }
            if (b == null) {
                return a;
            }
            return a + b;
        }

        /** 数量 */
        private static Long number(Integer amount) {
            return amount == null || amount < 0 ? null : amount.longValue();
        }

        Tokens tokens() {
            return tokens.get();
        }
    }

    /** 单次流式调用记账句柄：流内以最新非零 usage 覆盖，终结时幂等提交一次 */
    public static final class StreamTracker {
        /** 所属账本捕获 */
        private final Capture owner;
        /** 当前流最新观测到的非零用量 */
        private final AtomicReference<Tokens> latest = new AtomicReference<>();
        /** 防止完成/异常/取消/兜底重复入账 */
        private final AtomicBoolean committed = new AtomicBoolean(false);

        private StreamTracker(Capture owner) {
            this.owner = owner;
        }

        /** 记录当前流的一个响应块；仅当 totalTokens 大于 0 时覆盖本流最新用量 */
        public void onChunk(ChatResponse response) {
            Tokens observed = Capture.extractTokens(response);
            if (observed != null) {
                latest.set(observed);
            }
        }

        /** 将本流最新观测用量一次性累加回所属 Capture；重复调用无副作用 */
        public void finish() {
            if (!committed.compareAndSet(false, true)) {
                return;
            }
            Tokens streamTokens = latest.get();
            if (streamTokens != null) {
                owner.accumulate(streamTokens);
            }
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
