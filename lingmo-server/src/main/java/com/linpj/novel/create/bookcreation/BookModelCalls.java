package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.pojo.pipeline.BookExecutionClaim;
import com.linpj.novel.create.security.StreamSensitiveHitException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.function.Supplier;

@Component
public class BookModelCalls {
    private final BookModelLedger ledger;

    public BookModelCalls(BookModelLedger ledger) {
        this.ledger = ledger;
    }

    public <T> T execute(BookExecutionClaim claim, String node, Supplier<T> call) {
        var reservation = ledger.reserve(claim, node, Instant.now());
        var usage = new BookModelUsage.Capture();
        T result;
        try {
            result = BookModelUsage.capture(usage, call);
        } catch (StreamSensitiveHitException stop) {
            ledger.settle(reservation, usage.tokens(), null);
            throw stop;
        } catch (RuntimeException error) {
            Instant now = Instant.now();
            var failure = BookModelFailure.classify(error, now).forAttempt(reservation.failures() + 1, now);
            ledger.settle(reservation, usage.tokens(), failure);
            throw failure;
        }
        ledger.settle(reservation, usage.tokens(), null);
        return result;
    }
}
