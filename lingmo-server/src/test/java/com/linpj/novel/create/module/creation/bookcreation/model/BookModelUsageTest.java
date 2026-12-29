package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link BookModelUsage} 多步累加与流式记账句柄测试。
 */
class BookModelUsageTest {

    private static ChatResponse responseWithUsage(Integer prompt, Integer completion, Integer total) {
        Usage usage = new Usage() {
            @Override
            public Integer getPromptTokens() {
                return prompt;
            }

            @Override
            public Integer getCompletionTokens() {
                return completion;
            }

            @Override
            public Integer getTotalTokens() {
                return total;
            }

            @Override
            public Object getNativeUsage() {
                return null;
            }
        };
        return new ChatResponse(List.of(), ChatResponseMetadata.builder().usage(usage).build());
    }

    @Test
    void observeAccumulatesAcrossMultipleBlockingStepsInOneCapture() {
        BookModelUsage.Capture capture = new BookModelUsage.Capture();

        capture.observe(responseWithUsage(100, 50, 150));
        capture.observe(responseWithUsage(200, 80, 280));

        assertEquals(new BookModelUsage.Tokens(300L, 130L, 430L), capture.tokens());
    }

    @Test
    void observeHandlesNullablePromptOrCompletionTokensCleanly() {
        BookModelUsage.Capture capture = new BookModelUsage.Capture();

        capture.observe(responseWithUsage(null, 50, 50));
        capture.observe(responseWithUsage(100, null, 100));
        capture.observe(responseWithUsage(null, null, 25));
        assertEquals(new BookModelUsage.Tokens(100L, 50L, 175L), capture.tokens());

        BookModelUsage.Capture bothNull = new BookModelUsage.Capture();
        bothNull.observe(responseWithUsage(null, null, 40));
        bothNull.observe(responseWithUsage(null, null, 60));
        assertEquals(new BookModelUsage.Tokens(null, null, 100L), bothNull.tokens());
    }

    @Test
    void streamTrackerOverwritesWithinSingleStreamAndCommitsOnceIdempotently() {
        BookModelUsage.Capture capture = new BookModelUsage.Capture();
        capture.observe(responseWithUsage(100, 50, 150));

        BookModelUsage.StreamTracker tracker = capture.beginStream();
        tracker.onChunk(responseWithUsage(20, 10, 30));
        tracker.onChunk(responseWithUsage(20, 40, 60));
        // 尾部无 usage 或 total=0 的 chunk 不得清零已观测的流式用量
        tracker.onChunk(responseWithUsage(0, 0, 0));
        tracker.onChunk(new ChatResponse(List.of()));

        tracker.finish();
        tracker.finish();

        assertEquals(new BookModelUsage.Tokens(120L, 90L, 210L), capture.tokens());
    }

    @Test
    void streamTrackerCommitsObservedUsageWhenStreamErrorsMidway() {
        BookModelUsage.Capture capture = new BookModelUsage.Capture();
        BookModelUsage.StreamTracker tracker = capture.beginStream();

        Flux<ChatResponse> stream = Flux.concat(
                Flux.just(responseWithUsage(30, 12, 42)),
                Flux.error(new StreamSensitiveHitException(List.of(), "已下发部分正文"))
        )
                .doOnNext(tracker::onChunk)
                .doFinally(signal -> tracker.finish());

        assertThrows(StreamSensitiveHitException.class, () -> stream.blockLast());
        // 再次调用 finish() 亦不得重复入账
        tracker.finish();

        assertEquals(new BookModelUsage.Tokens(30L, 12L, 42L), capture.tokens());
    }
}
