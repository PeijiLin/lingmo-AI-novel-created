package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.function.Supplier;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;

/** 书籍模型调用类 */
@Component
public class BookModelCalls {
    /** 账本 */
    private final BookModelLedger ledger;

    public BookModelCalls(BookModelLedger ledger) {
        this.ledger = ledger;
    }

    /** 执行 */
    public <T> T execute(BookExecutionClaim claim, String node, Supplier<T> call) {
        var reservation = ledger.reserve(claim, node, Instant.now());
        var usage = new BookModelUsage.Capture();
        T result;
        try {
            result = BookModelUsage.capture(usage, call);
        } catch (StreamSensitiveHitException stop) {
            ledger.settle(reservation, usage.tokens(), null);
            throw stop;
        } catch (BookAgentStrictOutcomes.WaitingAuthorException waiting) {
            // A4：人工卡点不是模型故障——用量照实入账后透传，由整书执行器持久化请求。
            ledger.settle(reservation, usage.tokens(), null);
            throw waiting;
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
