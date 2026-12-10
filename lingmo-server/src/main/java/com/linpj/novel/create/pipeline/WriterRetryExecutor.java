package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.agent.WriterAgent;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.pojo.pipeline.StageEvent;
import com.linpj.novel.create.pojo.pipeline.WriterContext;
import com.linpj.novel.create.security.FinalDraftGate;
import com.linpj.novel.create.security.StreamGuard;
import com.linpj.novel.create.security.StreamSafetyGate;
import com.linpj.novel.create.security.StreamSensitiveHitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 写作重试执行器（Task 8 自 CreationPipelineService 拆出）：Writer 单次调用的
 * 普通失败重试（1 次）与流式安全拦截截断重生成（1 次）统一收敛于此，主链路与
 * 候选链路共用同一执行语义（候选路径经 journal.model 录制且失败不重试）。
 *
 * <p>安全门 {@code streamSafetyGate} 可空（离线装配/单测缺位时直通透传）；
 * 重生成上限为代码常量（{@link #MAX_STREAM_REGENERATIONS}），防拦截-重生成死循环。
 * 逻辑与拆分前逐字一致。
 */
public final class WriterRetryExecutor {

    private static final Logger log = LoggerFactory.getLogger(WriterRetryExecutor.class);

    /** 中置流式拦截的最大重生成次数（一次为限，避免"拦截-重生成"死循环烧钱） */
    static final int MAX_STREAM_REGENERATIONS = 1;

    private final WriterAgent writerAgent;
    private final StreamSafetyGate streamSafetyGate;

    public WriterRetryExecutor(WriterAgent writerAgent, StreamSafetyGate streamSafetyGate) {
        this.writerAgent = writerAgent;
        this.streamSafetyGate = streamSafetyGate;
    }

    public WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                  ReviewReport review, String draft) {
        return writeWithRetry(context, emitter, review, draft, null, null);
    }

    public WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                  ReviewReport review, String draft,
                                                  CreationPipelineService.CandidateJournal candidate,
                                                  String node) {
        int attempt = 0;
        int regenerations = 0;
        while (true) {
            final boolean isRetry = attempt > 0;
            StringBuilder retryBuffer = isRetry ? new StringBuilder() : null;
            Consumer<String> downstream = isRetry ? retryBuffer::append : emitter::emitContent;
            StreamGuard guard = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
            Consumer<String> sink = guard == null ? downstream : guard.guarded(downstream);
            int round = Math.max(1, attempt + 1);
            if (candidate != null) {
                candidate.renew();
            }
            try {
                var currentReview = review;
                var currentDraft = draft;
                Supplier<WriterAgent.WriteResult> call = currentReview == null
                        ? () -> writerAgent.write(context, sink)
                        : () -> writerAgent.rewrite(context, currentDraft, currentReview, round, sink);
                var result = candidate == null ? call.get()
                        : candidate.model(regenerations == 0 ? node : node + ":STREAM_REPAIR", call);
                if (guard != null) {
                    guard.flush(downstream); // 尾巴补齐（跨包窗口留下的未下发字符）
                }
                if (isRetry) {
                    // 重试成功：REVISION 事件重置客户端缓冲（抹去失败尝试的部分内容）后下发完整产出
                    emitter.emitStage(StageEvent.revision(StageCode.WRITING, attempt + 1));
                    emitter.emitContent(result.text());
                }
                return result;
            } catch (StreamSensitiveHitException hit) {
                if (streamSafetyGate == null || regenerations >= MAX_STREAM_REGENERATIONS) {
                    if (streamSafetyGate != null) {
                        streamSafetyGate.recordReject(context.getBookId(), context.getChapterId(),
                                hit.hits(), hit.partialText().length());
                    }
                    log.warn("流式中置拦截无法恢复（已重生成 {} 次），任务失败: hits={}",
                            regenerations, FinalDraftGate.describe(hit.hits()));
                    if (candidate != null) {
                        throw new CreationPipelineService.CandidateRejected("候选正文触发流式安全拦截", hit);
                    }
                    throw hit;
                }
                regenerations++;
                streamSafetyGate.recordRewrite(context.getBookId(), context.getChapterId(),
                        hit.hits(), hit.partialText().length());
                log.warn("流式中置拦截：命中即断，截断重生成（第 {} 次）: hits={}",
                        regenerations, FinalDraftGate.describe(hit.hits()));
                // REVISION 作废客户端已收到的部分（与择优回退/重写轮次同一协议语义，前端无需改动）
                emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
                // 截断重生成：以已下发正文为原稿 + 与 POST 层同一份"只改表达"的修复指令
                draft = hit.partialText(); // 可能为空串：此时等价于"带避雷清单重写"，仍走同一修订链路
                review = FinalDraftGate.repairReport(hit.hits());
                attempt = 0; // 本次不计入普通失败重试次数
            } catch (Exception e) {
                if (candidate != null) {
                    throw e;
                }
                attempt++;
                if (attempt > 1) {
                    throw e; // 重试 1 次仍失败：管道失败
                }
                log.warn("Writer 调用失败，重试第 {} 次: {}", attempt, e.getMessage());
            }
        }
    }
}
