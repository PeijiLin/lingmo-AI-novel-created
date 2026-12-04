package com.linpj.novel.create.bookcreation;

import org.springframework.ai.chat.model.ChatResponse;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Captures the provider's usage even when validating its response subsequently fails. */
public final class BookModelUsage {
    private static final ThreadLocal<Capture> CURRENT = new ThreadLocal<>();

    private BookModelUsage() {}

    public record Tokens(Long input, Long output, long total) {}

    public static final class Capture {
        private final AtomicReference<Tokens> tokens = new AtomicReference<>();

        public void observe(ChatResponse response) {
            var usage = response == null ? null : response.getMetadata().getUsage();
            if (usage != null && usage.getTotalTokens() != null && usage.getTotalTokens() > 0) {
                tokens.set(new Tokens(number(usage.getPromptTokens()), number(usage.getCompletionTokens()),
                        usage.getTotalTokens()));
            }
        }

        private static Long number(Integer amount) {
            return amount == null || amount < 0 ? null : amount.longValue();
        }

        Tokens tokens() {
            return tokens.get();
        }
    }

    public static Capture current() {
        return CURRENT.get();
    }

    static <T> T capture(Capture capture, Supplier<T> action) {
        CURRENT.set(capture);
        try {
            return action.get();
        } finally {
            CURRENT.remove();
        }
    }
}
