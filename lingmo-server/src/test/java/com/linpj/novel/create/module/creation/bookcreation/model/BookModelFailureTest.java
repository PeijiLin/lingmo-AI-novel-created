package com.linpj.novel.create.module.creation.bookcreation.model;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class BookModelFailureTest {
    private final Instant now = Instant.parse("2026-12-04T06:00:00Z");

    @Test
    void observesRetryAfterAndBoundsAutomaticAttempts() {
        var failure = BookModelFailure.classify(http(429, "rate_limit_exceeded", "20"), now);
        assertEquals(BookModelFailure.Kind.RATE_LIMIT, failure.kind());
        assertFalse(failure.uncertain());
        assertEquals(now.plusSeconds(20), failure.retryAt(1, now));
        assertNull(failure.retryAt(4, now));
    }

    @Test
    void differentiatesQuotaAuthorizationAndUncertainTimeout() {
        var quota = BookModelFailure.classify(http(429, "insufficient_quota", "20"), now);
        assertEquals(BookModelFailure.Kind.QUOTA, quota.kind());
        assertNull(quota.retryAt(1, now));
        assertEquals(BookModelFailure.Kind.AUTHENTICATION, BookModelFailure.classify(http(401, "", null), now).kind());
        var timeout = BookModelFailure.classify(new IllegalStateException(new SocketTimeoutException()), now);
        assertEquals(BookModelFailure.Kind.TIMEOUT, timeout.kind());
        assertTrue(timeout.uncertain());
        var secondRetry = timeout.retryAt(2, now);
        assertFalse(secondRetry.isBefore(now.plusSeconds(15)));
        assertTrue(secondRetry.isBefore(now.plusSeconds(19)));
    }

    @Test
    void classifyWriterTimeoutIsRetryableTimeout() {
        var failure = BookModelFailure.classify(
                new com.linpj.novel.create.module.creation.agent.WriterTimeoutException(
                        "Timeout on blocking read for 180000000000 nanoseconds",
                        new java.util.concurrent.TimeoutException("Timeout on blocking read")),
                now);

        assertEquals(BookModelFailure.Kind.TIMEOUT, failure.kind());
        assertTrue(failure.uncertain());
        assertNotNull(failure.retryAt(1, now), "超时应走 5/15/45 秒退避重试");
    }

    @Test
    void classifyPlainIllegalStateStaysResponse() {
        var failure = BookModelFailure.classify(new IllegalStateException("boom"), now);

        assertEquals(BookModelFailure.Kind.RESPONSE, failure.kind());
        assertNull(failure.retryAt(1, now), "非超时异常不得被误判为可重试 TIMEOUT");
    }

    private RestClientResponseException http(int status, String code, String retryAfter) {
        var headers = new HttpHeaders();
        if (retryAfter != null) {
            headers.add(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        String body = "{\"error\":{\"code\":\"" + code + "\"}}";
        return new RestClientResponseException("model", status, "model", headers,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }
}
