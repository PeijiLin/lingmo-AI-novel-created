package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import com.linpj.novel.create.module.creation.mapper.BookPlanMapper;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;

/** 书籍模型账本类 */
@Service
public class BookModelLedger {
    record Reservation(String id, long bookId, long failures) {}

    /** 调用 */
    private final BookModelCallMapper calls;
    /** 书籍 */
    private final BookPlanMapper books;
    /** 预算 */
    private final PipelineBudgetProperties budget;
    /** reservation令牌 */
    private final long reservationTokens;

    /** 书籍模型账本 */
    public BookModelLedger(BookModelCallMapper calls, BookPlanMapper books, PipelineBudgetProperties budget,
                           @Value("${novel.book-creation.reserve-tokens-per-call:32000}") long reservationTokens) {
        if (reservationTokens < 1) {
            throw new IllegalArgumentException("整书模型调用预算预留必须大于零");
        }
        this.calls = calls;
        this.books = books;
        this.budget = budget;
        this.reservationTokens = reservationTokens;
    }

    /** reserve */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public Reservation reserve(BookExecutionClaim claim, String node, Instant now) {
        if (books.lockBook(claim.bookId()) == null
                || calls.lockExecution(claim.bookId(), claim.taskId(), claim.generation()) == null) {
            throw new BookLeaseLost();
        }
        var previous = calls.latest(claim.taskId(), node);
        if (previous != null && previous.failureCode() != null
                && (previous.retryAt() == null || now.isBefore(previous.retryAt()))) {
            throw BookModelFailure.prior(previous.failureCode(), previous.retryAt());
        }
        long ceiling = budget.getBook().getMaxTokens();
        if (ceiling > 0 && ceiling - calls.chargedOrHeld(claim.bookId()) < reservationTokens) {
            throw BookModelFailure.of(BookModelFailure.Kind.BUDGET, false);
        }
        long failures = calls.failedOrInterruptedCalls(claim.taskId(), node);
        if (failures > BookModelFailure.MAX_RETRIES) {
            throw BookModelFailure.of(BookModelFailure.Kind.TIMEOUT, true);
        }
        String id = UUID.randomUUID().toString();
        if (calls.reserve(id, claim.bookId(), claim.taskId(), node, claim.generation(), reservationTokens) != 1) {
            throw new IllegalStateException("整书模型预算预留未写入");
        }
        return new Reservation(id, claim.bookId(), failures);
    }

    /** 结算 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void settle(Reservation call, BookModelUsage.Tokens tokens, BookModelFailure failure) {
        books.lockBook(call.bookId());
        String status = tokens != null ? "USED" : failure == null || failure.uncertain() ? "UNCERTAIN" : "RELEASED";
        calls.settle(call.id(), status, tokens == null ? null : tokens.input(), tokens == null ? null : tokens.output(),
                tokens == null ? null : tokens.total(), failure == null ? null : failure.kind().name(),
                failure == null ? null : failure.scheduledAt());
    }
}
