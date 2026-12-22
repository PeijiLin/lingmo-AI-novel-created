package com.linpj.novel.create.module.creation.config;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class BookChatModelTest {
    @Test
    void synchronousRequestExposesProviderHeadersWithoutRetrying() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var attempts = new AtomicInteger();
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                attempts.incrementAndGet();
                byte[] body = "{\"error\":{\"code\":\"rate_limit_exceeded\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add(HttpHeaders.RETRY_AFTER, "12");
                exchange.sendResponseHeaders(429, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var failure = assertThrows(RestClientResponseException.class,
                    () -> model(server, Duration.ofSeconds(5)).call(new Prompt("test")));
            assertEquals(429, failure.getStatusCode().value());
            assertEquals("12", failure.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER));
            assertEquals(1, attempts.get());
            var streamed = assertThrows(WebClientResponseException.class, () ->
                    model(server, Duration.ofSeconds(5)).stream(new Prompt("test")).blockLast(Duration.ofSeconds(8)));
            assertEquals(429, streamed.getStatusCode().value());
            assertEquals("12", streamed.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
            assertEquals(2, attempts.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void stalledHttpRequestReturnsControlToTheWorker() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var finish = new CountDownLatch(1);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                finish.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            var failure = assertThrows(ResourceAccessException.class,
                    () -> model(server, Duration.ofMillis(250)).call(new Prompt("test")));
            assertInstanceOf(HttpTimeoutException.class, failure.getCause());
        } finally {
            finish.countDown();
            server.stop(0);
        }
    }

    private static org.springframework.ai.chat.model.ChatModel model(HttpServer server, Duration timeout) {
        return BookChatModel.create("http://127.0.0.1:" + server.getAddress().getPort(), "fake-key", "fake-model", timeout);
    }
}
