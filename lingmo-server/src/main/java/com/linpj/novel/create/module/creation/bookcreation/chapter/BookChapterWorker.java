package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.utils.DraftStreamSanitizer;
import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.creation.pipeline.budget.BudgetExhaustedException;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateJournal;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateCheckpoint;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateOutcome;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService.CandidateRejected;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService;
import com.linpj.novel.create.module.creation.bookcreation.director.BookAgentStrictOutcomes;
import com.linpj.novel.create.module.creation.bookcreation.plan.BookAuthorReplyContext;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.run.BookRunEventPublisher;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelUsage;

/** 书籍章节工作者类 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookChapterWorker {
    /** 执行 */
    private final BookChapterExecutionService execution;
    /** 流水线 */
    private final CreationPipelineService pipeline;
    /** 守卫 */
    private final InputGuard guard;
    /** 审计 */
    private final SafetyAuditService audit;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型调用 */
    private final BookModelCalls modelCalls;
    /** 作者请求 */
    private final AuthorRequestService authorRequests;
    /** 用户模型引用解析（setter 注入；未注入/手工装配时保持平台模型路径） */
    private BookModelRefResolver modelRefs;
    /** 整书 run 级 SSE 事件发布器（可选注入；未注入时保持丢弃模式） */
    private BookRunEventPublisher eventPublisher;

    public BookChapterWorker(BookChapterExecutionService execution, CreationPipelineService pipeline,
                             InputGuard guard, SafetyAuditService audit, BookLeaseHeartbeat heartbeats,
                             BookModelCalls modelCalls, AuthorRequestService authorRequests) {
        this.execution = execution;
        this.pipeline = pipeline;
        this.guard = guard;
        this.audit = audit;
        this.heartbeats = heartbeats;
        this.modelCalls = modelCalls;
        this.authorRequests = authorRequests;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModelRefs(BookModelRefResolver modelRefs) {
        this.modelRefs = modelRefs;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEventPublisher(BookRunEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /** 处理 */
    public void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        var claim = execution.claim(taskId);
        if (claim == null) {
            return;
        }
        BookChapterExecutionService.Work work;
        try {
            work = execution.load(claim);
        } catch (BusinessException e) {
            execution.rejectInvalid(claim, e.getMessage());
            return;
        }
        try (var watch = heartbeats.start(() -> execution.renew(work))) {
            CandidateOutcome outcome;
            try {
                precheck(work.snapshot());
                try (var replies = BookAuthorReplyContext.scope(authorRequests::replyForResume)) {
                    var modelRef = modelRefs == null ? null
                            : modelRefs.resolveForBook(work.snapshot().bookId(), work.snapshot().effectiveMode());
                    outcome = pipeline.runCandidate(taskId, work.snapshot(), journal(work, watch), modelRef);
                }
            } catch (BookAgentStrictOutcomes.WaitingAuthorException waiting) {
                // A4：章内 ask_human 不是失败——持久化作者请求并挂起，答复后恢复原节点。
                watch.check();
                execution.suspend(work, waiting);
                return;
            } catch (BookModelFailure failure) {
                watch.check();
                execution.modelFailed(work, failure);
                return;
            } catch (CandidateRejected | BudgetExhaustedException e) {
                watch.check();
                execution.reject(work, e.getMessage());
                return;
            }
            // Persistence failures propagate to the consumer for re-delivery; finish is one transaction.
            watch.check();
            execution.finish(work, outcome);
        } catch (BookLeaseLost ignored) {
            // The coordinator reissues work after the previous lease actually expires.
        }
    }

    /** precheck */
    private void precheck(BookCreationSnapshot snapshot) {
        var input = new AiChatRequest();
        input.setBookId(snapshot.bookId());
        input.setTitle(snapshot.card().title());
        input.setUserInput(snapshot.instruction());
        input.setTargetWordCount(snapshot.card().targetWords());
        var verdict = guard.precheck(input);
        if (verdict.blocked() || verdict.flagged()) {
            audit.record(snapshot.bookId(), "PRE", verdict.category(),
                    verdict.blocked() ? "REJECT" : "FLAG", verdict.reason());
        }
        if (verdict.blocked()) {
            throw new CandidateRejected(verdict.reason());
        }
    }

    /** journal */
    private CandidateJournal journal(BookChapterExecutionService.Work work, BookLeaseHeartbeat.Watch watch) {
        ProgressEmitter emitter = createProgressEmitter(work);
        return new CandidateJournal() {
            @Override
            public void renew() {
                watch.check();
                execution.renew(work);
            }

            @Override
            public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText,
                              String resumeInputHash) {
                watch.check();
                execution.record(work, stage, round, artifact, tokens, checkedText, resumeInputHash);
            }

            @Override
            public CandidateCheckpoint recover(StageCode stage, int round, String inputHash) {
                watch.check();
                return execution.checkpoint(work, stage, round, inputHash);
            }

            @Override
            public long recordedTokens() {
                return execution.recordedTokens(work);
            }

            @Override
            public <T> T model(String node, Supplier<T> call) {
                watch.check();
                var capture = new BookModelUsage.Capture();
                var binding = work.binding();
                capture.bind(new BookModelUsage.Binding(binding.runId(), work.claim().planId(),
                        binding.chapterKey().toString(), binding.snapshotId(), binding.fingerprint()));
                return BookModelUsage.capture(capture,
                        () -> modelCalls.execute(work.claim(), node, call));
            }

            @Override
            public ProgressEmitter progressEmitter() {
                return emitter;
            }
        };
    }

    /** 构造章节级桥接发射器（无 eventPublisher 时退化为丢弃模式，零性能/行为影响） */
    private ProgressEmitter createProgressEmitter(BookChapterExecutionService.Work work) {
        BookRunEventPublisher publisher = this.eventPublisher;
        if (publisher == null) {
            return ProgressEmitter.discarding();
        }
        long runId = work.binding().runId();
        String chapterKey = work.binding().chapterKey() == null ? null : work.binding().chapterKey().toString();
        int ordinal = work.snapshot() == null ? 0 : work.snapshot().ordinal();
        AtomicBoolean pendingReset = new AtomicBoolean(false);
        ProgressEmitter emitter = ProgressEmitter.bridging(Duration.ofMillis(60), 64, (event, data) -> {
            if ("stage".equals(event)) {
                StageEvent stageEvent = JsonUtil.fromJson(data, StageEvent.class);
                if (stageEvent != null) {
                    String code = stageEvent.getCode();
                    String status = stageEvent.getStatus();
                    int round = stageEvent.getRound() == null ? 0 : stageEvent.getRound();
                    if ("REVISION".equals(status)) {
                        pendingReset.set(true);
                    }
                    publisher.publishStage(runId, chapterKey, ordinal, code, status, round);
                }
            } else if ("content".equals(event)) {
                @SuppressWarnings("unchecked")
                Map<String, Object> payload = JsonUtil.fromJson(data, Map.class);
                Object textObj = payload == null ? null : payload.get("text");
                String text = textObj == null ? "" : textObj.toString();
                if (!text.isEmpty()) {
                    boolean reset = pendingReset.getAndSet(false);
                    publisher.publishDelta(runId, chapterKey, ordinal, text, reset);
                }
            }
        });
        emitter.setContentFilter(new DraftStreamSanitizer());
        return emitter;
    }
}
