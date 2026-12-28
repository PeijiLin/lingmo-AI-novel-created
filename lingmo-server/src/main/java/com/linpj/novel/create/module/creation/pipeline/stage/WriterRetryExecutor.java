package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.WriteCapture;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.security.FinalDraftGate;
import com.linpj.novel.create.module.creation.security.StreamGuard;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import com.linpj.novel.create.module.creation.security.StreamSensitiveHitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import com.linpj.novel.create.module.creation.pipeline.candidate.CandidateCheckpointStore;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 写作重试执行器（Task 8 自 CreationPipelineService 拆出）：Writer 单次调用的
 * 普通失败重试（1 次）与流式安全拦截截断重生成（1 次）统一收敛于此，主链路与
 * 候选链路共用同一执行语义（候选路径经 journal.model 录制且失败不重试）。
 *
 * <p>断点续写（partial-resume 开关）：开关开且首轮中断、半截稿达标时，先把断点
 * 落盘（候选链路），再从裁剪到句末的前缀续写一次；续写失败按既有语义降级
 *（候选抛出、主链路整章重试 1 次），续写中流式安全命中走既有截断重生成。
 * 开关关时走旧签名调用，行为与改造前一致。
 *
 * <p>安全门 {@code streamSafetyGate} 可空（离线装配/单测缺位时直通透传）；
 * 重生成上限为代码常量（{@link #MAX_STREAM_REGENERATIONS}），防拦截-重生成死循环。
 */
public final class WriterRetryExecutor {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(WriterRetryExecutor.class);

    /** 中置流式拦截的最大重生成次数（一次为限，避免"拦截-重生成"死循环烧钱） */
    static final int MAX_STREAM_REGENERATIONS = 1;

    /** 断点续写最小半截稿长度（不足则整章重试，避免碎片续写污染接缝） */
    public static final int MIN_PARTIAL_CHARS = 200;

    /** 断点续写选项：enabled=是否续写；partialKey=候选链路断点指纹（主链路为 null，不落盘） */
    public record ResumeOptions(boolean enabled, String partialKey) {
        /** 关闭态常量（旧重载统一委托此值，保证开关关零分支漂移） */
        public static final ResumeOptions DISABLED = new ResumeOptions(false, null);
    }

    /** 写作者智能体 */
    private final WriterAgent writerAgent;
    /** 流安全门禁 */
    private final StreamSafetyGate streamSafetyGate;

    /** 构造执行器（streamSafetyGate 可空） */
    public WriterRetryExecutor(WriterAgent writerAgent, StreamSafetyGate streamSafetyGate) {
        this.writerAgent = writerAgent;
        this.streamSafetyGate = streamSafetyGate;
    }

    /** 主链路无续写开关重载（等价 DISABLED） */
    public WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                  ReviewReport review, String draft) {
        return writeWithRetry(context, emitter, review, draft, null, null, ResumeOptions.DISABLED);
    }

    /** 候选链路旧重载（等价 DISABLED，仅供尚未接线调用点） */
    public WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                  ReviewReport review, String draft,
                                                  CreationPipelineService.CandidateJournal candidate,
                                                  String node) {
        return writeWithRetry(context, emitter, review, draft, candidate, node, ResumeOptions.DISABLED);
    }

    /**
     * 带断点续写选项的写作执行：首轮失败且半截稿达标时尝试续写一次，
     * 其余路径（重试/截断重生成/候选不重试）与既有语义逐字不变。
     */
    public WriterAgent.WriteResult writeWithRetry(WriterContext context, ProgressEmitter emitter,
                                                  ReviewReport review, String draft,
                                                  CreationPipelineService.CandidateJournal candidate,
                                                  String node, ResumeOptions resume) {
        ResumeOptions opts = resume == null ? ResumeOptions.DISABLED : resume;
        int attempt = 0;
        int regenerations = 0;
        boolean resumeTried = false;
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
            // 仅首轮且开关开、尚未续写过时抓半截稿；其余走旧签名（开关关行为零漂移）
            WriteCapture capture = opts.enabled() && attempt == 0 && !resumeTried ? new WriteCapture() : null;
            try {
                var currentReview = review;
                var currentDraft = draft;
                Supplier<WriterAgent.WriteResult> call;
                if (currentReview == null) {
                    call = capture != null ? () -> writerAgent.write(context, sink, capture)
                            : () -> writerAgent.write(context, sink);
                } else {
                    call = capture != null
                            ? () -> writerAgent.rewrite(context, currentDraft, currentReview, round, sink, capture)
                            : () -> writerAgent.rewrite(context, currentDraft, currentReview, round, sink);
                }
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
                // 断点续写：开关开、首轮、未续写过、半截稿达标时尝试一次（只一次，防接缝无限续）
                if (opts.enabled() && !resumeTried && attempt == 0 && capture != null
                        && capture.text().length() >= MIN_PARTIAL_CHARS) {
                    resumeTried = true;
                    String prefix = WriterAgent.trimToSentence(capture.text());
                    if (candidate != null && opts.partialKey() != null) {
                        try {
                            candidate.write(StageCode.WRITING, CandidateCheckpointStore.PARTIAL_DRAFT_ROUND,
                                    Map.of("text", prefix, "partial", true), 0, prefix, opts.partialKey());
                        } catch (Exception persistEx) {
                            // 落盘失败只损失跨代续写资格，绝不掩盖中断异常、绝不阻断本次续写
                            log.warn("断点落盘失败（续写照常）: node={}, error={}", node, persistEx.getMessage());
                        }
                    }
                    log.warn("Writer 中断后断点续写: node={}, partialChars={}, prefixChars={}",
                            node, capture.text().length(), prefix.length());
                    emitter.emitStage(StageEvent.revision(StageCode.WRITING, round, true));
                    emitter.emitContent(prefix);
                    StreamGuard contGuard = streamSafetyGate == null ? null : streamSafetyGate.newGuard();
                    Consumer<String> contSink = contGuard == null ? emitter::emitContent
                            : contGuard.guarded(emitter::emitContent);
                    var contReview = review;
                    var contDraft = draft;
                    try {
                        Supplier<WriterAgent.WriteResult> contCall = () -> writerAgent.continueDraft(
                                context, prefix, capture.tokens(), contReview, contDraft, round, contSink);
                        var contResult = candidate == null ? contCall.get()
                                : candidate.model(node + ":CONT", contCall);
                        if (contGuard != null) {
                            contGuard.flush(emitter::emitContent);
                        }
                        log.warn("Writer 断点续写完成: node={}, resume=partial, chars={}",
                                node, contResult.text().length());
                        return contResult;
                    } catch (StreamSensitiveHitException contHit) {
                        // 安全命中放弃续写：走与首写命中同一套截断重生成语义
                        if (streamSafetyGate == null || regenerations >= MAX_STREAM_REGENERATIONS) {
                            if (streamSafetyGate != null) {
                                streamSafetyGate.recordReject(context.getBookId(), context.getChapterId(),
                                        contHit.hits(), contHit.partialText().length());
                            }
                            log.warn("断点续写流式拦截无法恢复，任务失败: hits={}",
                                    FinalDraftGate.describe(contHit.hits()));
                            if (candidate != null) {
                                throw new CreationPipelineService.CandidateRejected("候选正文触发流式安全拦截", contHit);
                            }
                            throw contHit;
                        }
                        regenerations++;
                        streamSafetyGate.recordRewrite(context.getBookId(), context.getChapterId(),
                                contHit.hits(), contHit.partialText().length());
                        log.warn("断点续写流式命中，放弃续写转截断重生成（第 {} 次）: hits={}",
                                regenerations, FinalDraftGate.describe(contHit.hits()));
                        emitter.emitStage(StageEvent.revision(StageCode.WRITING, round));
                        draft = contHit.partialText();
                        review = FinalDraftGate.repairReport(contHit.hits());
                        attempt = 0;
                        continue;
                    } catch (Exception contEx) {
                        // 续写失败：候选原样抛出（worker 分类 defer）；主链路计一次 attempt 整章重试
                        if (candidate != null) {
                            throw contEx;
                        }
                        attempt++;
                        if (attempt > 1) {
                            throw contEx;
                        }
                        log.warn("Writer 断点续写失败，整章重试第 {} 次: {}", attempt, contEx.getMessage());
                        continue;
                    }
                }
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
