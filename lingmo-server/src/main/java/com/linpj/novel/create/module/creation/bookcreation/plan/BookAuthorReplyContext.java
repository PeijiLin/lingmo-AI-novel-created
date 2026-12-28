package com.linpj.novel.create.module.creation.bookcreation.plan;

import java.util.function.Function;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelUsage;

/**
 * A4：章内作者答复的线程绑定（与 {@link BookModelUsage} 同模式）。
 *
 * <p>AgentMessages 重放 ask_human 步时以 requestId 查询该答复：答复已持久化，
 * 同一请求只注入一次；未绑定（旧单章路径/测试）时保持原占位文本。
 */
public final class BookAuthorReplyContext {
    /** CURRENT */
    private static final ThreadLocal<Function<String, String>> CURRENT = new ThreadLocal<>();

    private BookAuthorReplyContext() {
    }

    /** 当前 */
    public static Function<String, String> current() {
        return CURRENT.get();
    }

    /** 作用域关闭无受检异常（try-with-resources 友好）。 */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /** 作用域 */
    public static Scope scope(Function<String, String> loader) {
        Function<String, String> outer = CURRENT.get();
        CURRENT.set(loader);
        return () -> {
            if (outer == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(outer);
            }
        };
    }
}
