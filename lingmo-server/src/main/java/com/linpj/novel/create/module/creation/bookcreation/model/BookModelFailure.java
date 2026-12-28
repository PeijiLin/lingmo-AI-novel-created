package com.linpj.novel.create.module.creation.bookcreation.model;

import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;

/** 书籍模型失败类 */
public final class BookModelFailure extends RuntimeException {
    /** 类别枚举 */
    public enum Kind {
        RATE_LIMIT("模型限流", true), QUOTA("模型额度不足", false),
        AUTHENTICATION("模型鉴权失败", false), TIMEOUT("模型请求超时", true),
        UPSTREAM("模型服务暂时不可用", true), BUDGET("作品用量预算不足", false),
        RESPONSE("模型请求或响应无效", false);

        /** 消息 */
        private final String message;
        /** 是否可重试的 */
        private final boolean retryable;

        Kind(String message, boolean retryable) {
            this.message = message;
            this.retryable = retryable;
        }
    }

    /** BACKOFFSECONDS */
    private static final long[] BACKOFF_SECONDS = {5, 15, 45};
    /** MAXRETRIES */
    static final int MAX_RETRIES = BACKOFF_SECONDS.length;
    /** 类别 */
    private final Kind kind;
    /** 是否uncertain */
    private final boolean uncertain;
    /** 重试之后 */
    private final Duration retryAfter;
    /** 已调度时间 */
    private final Instant scheduledAt;

    private BookModelFailure(Kind kind, boolean uncertain, Duration retryAfter, Instant scheduledAt) {
        super(kind.message + (kind.retryable && scheduledAt == null ? "，自动重试已用尽" : ""));
        this.kind = kind;
        this.uncertain = uncertain;
        this.retryAfter = retryAfter;
        this.scheduledAt = scheduledAt;
    }

    /** of */
    public static BookModelFailure of(Kind kind, boolean uncertain) {
        return new BookModelFailure(kind, uncertain, null, null);
    }

    /** prior */
    static BookModelFailure prior(String kind, Instant scheduledAt) {
        return new BookModelFailure(Kind.valueOf(kind), false, null, scheduledAt);
    }

    public Kind kind() {
        return kind;
    }

    boolean uncertain() {
        return uncertain;
    }

    public Instant scheduledAt() {
        return scheduledAt;
    }

    /** 尝试次数 */
    public BookModelFailure forAttempt(long failures, Instant now) {
        return new BookModelFailure(kind, uncertain, retryAfter, retryAt(failures, now));
    }

    /** 重试 */
    Instant retryAt(long failures, Instant now) {
        if (!kind.retryable || failures < 1 || failures > MAX_RETRIES) {
            return null;
        }
        if (retryAfter != null) {
            return now.plus(retryAfter);
        }
        long seconds = BACKOFF_SECONDS[(int) failures - 1];
        return now.plusSeconds(seconds).plusMillis(ThreadLocalRandom.current().nextLong(seconds * 250 + 1));
    }

    /** classify */
    static BookModelFailure classify(RuntimeException failure, Instant now) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof RestClientResponseException response) {
                return http(response.getStatusCode().value(), response.getResponseHeaders(), response.getResponseBodyAsString(), now);
            }
            if (cause instanceof WebClientResponseException response) {
                return http(response.getStatusCode().value(), response.getHeaders(), response.getResponseBodyAsString(), now);
            }
            if (cause instanceof TimeoutException || cause instanceof java.net.SocketTimeoutException
                    || cause instanceof java.net.http.HttpTimeoutException) {
                return of(Kind.TIMEOUT, true);
            }
            if (cause instanceof IOException) {
                return of(Kind.UPSTREAM, true);
            }
        }
        return of(Kind.RESPONSE, true);
    }

    /** HTTP */
    private static BookModelFailure http(int status, HttpHeaders headers, String body, Instant now) {
        Duration waiting = retryAfter(headers, now);
        if (status == 401 || status == 403) {
            return of(Kind.AUTHENTICATION, false);
        }
        String detail = body.toLowerCase(Locale.ROOT);
        if (status == 402 || (status == 429 && (detail.contains("insufficient_quota")
                || detail.contains("quota_exceeded") || detail.contains("billing_hard_limit")
                || detail.contains("insufficient balance") || detail.contains("余额不足")))) {
            return of(Kind.QUOTA, false);
        }
        if (status == 429) {
            return new BookModelFailure(Kind.RATE_LIMIT, false, waiting, null);
        }
        if (status == 408 || status == 504) {
            return new BookModelFailure(Kind.TIMEOUT, true, waiting, null);
        }
        if (status >= 500) {
            return new BookModelFailure(Kind.UPSTREAM, true, waiting, null);
        }
        return of(Kind.RESPONSE, false);
    }

    /** 重试之后 */
    private static Duration retryAfter(HttpHeaders headers, Instant now) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds < 0 ? null : Duration.ofSeconds(Math.min(seconds, 31_536_000));
        } catch (NumberFormatException ignored) {
            try {
                var date = ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                return date.isAfter(now) ? Duration.between(now, date) : Duration.ZERO;
            } catch (DateTimeParseException invalid) {
                return null;
            }
        }
    }
}
