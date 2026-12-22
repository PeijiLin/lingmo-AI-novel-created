package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.WriteCapture;
import com.linpj.novel.create.module.creation.agent.WriterAgent;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import com.linpj.novel.create.module.creation.pipeline.model.StageEvent;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.security.SensitiveTerms;
import com.linpj.novel.create.module.creation.security.StreamSafetyGate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.pipeline.ProgressEmitter;

/**
 * 写作重试执行器（Task 8 自 CreationPipelineService 拆出）：首次成功直达、
 * 普通失败重试 1 次（成功后 REVISION 重置缓冲）、二次失败抛出、候选路径失败不重试、
 * 流式安全命中截断后以定向修订重生成 1 次（候选路径转 CandidateRejected 的语义由
 * 服务层测试覆盖，此处只验主链路恢复）。
 */
class WriterRetryExecutorTest {

    private final WriterAgent writer = mock(WriterAgent.class);
    private final ProgressEmitter emitter = mock(ProgressEmitter.class);
    private final WriterContext context = mock(WriterContext.class);

    private WriterRetryExecutor executor() {
        return new WriterRetryExecutor(writer, null);
    }

    @Test
    void firstAttemptSuccessReturnsDirectly() {
        when(writer.write(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> sink = inv.getArgument(1);
            sink.accept("片段");
            return new WriterAgent.WriteResult("片段正文", 10L);
        });

        var result = executor().writeWithRetry(context, emitter, null, null);

        assertEquals("片段正文", result.text());
        verify(writer, times(1)).write(any(), any());
    }

    @Test
    void ordinaryFailureRetriesOnceThenSucceeds() {
        when(writer.write(any(), any()))
                .thenThrow(new RuntimeException("boom-1"))
                .thenReturn(new WriterAgent.WriteResult("重试正文", 20L));

        var result = executor().writeWithRetry(context, emitter, null, null);

        assertEquals("重试正文", result.text());
        verify(writer, times(2)).write(any(), any());
    }

    @Test
    void ordinaryFailureTwiceThrows() {
        when(writer.write(any(), any())).thenThrow(new RuntimeException("always down"));

        assertThrows(RuntimeException.class, () -> executor().writeWithRetry(context, emitter, null, null));
        verify(writer, times(2)).write(any(), any());
    }

    @Test
    void candidatePathFailureIsNotRetried() {
        when(writer.write(any(), any())).thenThrow(new RuntimeException("candidate boom"));
        var journal = new StubJournal();

        assertThrows(RuntimeException.class,
                () -> executor().writeWithRetry(context, emitter, null, null, journal, "WRITING:1"));
        verify(writer, times(1)).write(any(), any());
    }

    @Test
    void streamHitRegeneratesOnceViaRewrite() {
        // 真实安全门 + 内置基线词表（肢解）：首次写入命中即断流，截断重生成走定向修订
        StreamSafetyGate gate = new StreamSafetyGate(new SensitiveTerms(), null);
        WriterRetryExecutor exec = new WriterRetryExecutor(writer, gate);
        when(writer.write(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<String> sink = inv.getArgument(1);
            sink.accept("他被肢解了"); // 命中基线词 → StreamGuard 抛 StreamSensitiveHitException
            return new WriterAgent.WriteResult("不应到达", 1L);
        });
        when(writer.rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any()))
                .thenReturn(new WriterAgent.WriteResult("他倒下了", 30L));

        var result = exec.writeWithRetry(context, emitter, null, null);

        assertEquals("他倒下了", result.text());
        verify(writer, times(1)).rewrite(any(), any(), any(ReviewReport.class), any(Integer.class), any());
    }

    /** 足量半截稿（≥200 字且以句号结尾，trimToSentence 后不变） */
    private static final String LONG_PARTIAL = "正文。".repeat(90);

    /** 桩：首写经 capture 留下半截稿后抛错（模拟流中断） */
    private void stubInterruptedWrite(String partial) {
        when(writer.write(any(), any(), any(WriteCapture.class))).thenAnswer(inv -> {
            WriteCapture capture = inv.getArgument(2);
            capture.append(partial);
            throw new RuntimeException("stream broke");
        });
    }

    /** 桩：续写返回"入参前缀 + 续写段"（模拟真实 continueDraft 的合并语义） */
    private void stubContinueOk() {
        when(writer.continueDraft(any(), any(String.class), anyLong(), any(), any(), anyInt(), any()))
                .thenAnswer(inv -> new WriterAgent.WriteResult(inv.getArgument(1) + "续写段", 9L));
    }

    @Test
    void resumeOnInterruptAppendsContinuation() {
        stubInterruptedWrite(LONG_PARTIAL);
        stubContinueOk();

        var result = executor().writeWithRetry(context, emitter, null, null, null, null,
                new WriterRetryExecutor.ResumeOptions(true, null));

        assertEquals(LONG_PARTIAL + "续写段", result.text());
        verify(writer, times(1)).write(any(), any(), any(WriteCapture.class));
        verify(writer, times(1)).continueDraft(any(), eq(LONG_PARTIAL), anyLong(), isNull(), isNull(), anyInt(), any());
        // 续写开始先 REVISION 重置客户端缓冲（resume 标记让前端可区分续写与普通回锋），再下发裁剪前缀
        verify(emitter).emitStage(org.mockito.ArgumentMatchers.argThat(
                (StageEvent e) -> e != null && "REVISION".equals(e.getStatus()) && Boolean.TRUE.equals(e.getResume())));
        verify(emitter).emitContent(LONG_PARTIAL);
    }

    @Test
    void resumeDisabledMatchesLegacyRetryBehavior() {
        when(writer.write(any(), any()))
                .thenThrow(new RuntimeException("boom-1"))
                .thenReturn(new WriterAgent.WriteResult("重试正文", 20L));

        var result = executor().writeWithRetry(context, emitter, null, null, null, null,
                WriterRetryExecutor.ResumeOptions.DISABLED);

        assertEquals("重试正文", result.text());
        verify(writer, times(2)).write(any(), any());
        verify(writer, never()).write(any(), any(), any(WriteCapture.class));
        verify(writer, never()).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void shortPartialFallsBackToFullRetry() {
        stubInterruptedWrite("正文。".repeat(10)); // 30 字 < MIN_PARTIAL_CHARS
        when(writer.write(any(), any())).thenReturn(new WriterAgent.WriteResult("整章重写", 30L));

        var result = executor().writeWithRetry(context, emitter, null, null, null, null,
                new WriterRetryExecutor.ResumeOptions(true, null));

        assertEquals("整章重写", result.text());
        verify(writer, never()).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void continueFailureFallsBackToRetryOnce() {
        stubInterruptedWrite(LONG_PARTIAL);
        when(writer.continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any()))
                .thenThrow(new RuntimeException("continue boom"));
        when(writer.write(any(), any())).thenReturn(new WriterAgent.WriteResult("整章重写", 30L));

        var result = executor().writeWithRetry(context, emitter, null, null, null, null,
                new WriterRetryExecutor.ResumeOptions(true, null));

        assertEquals("整章重写", result.text());
        verify(writer, times(1)).write(any(), any(), any(WriteCapture.class));
        verify(writer, times(1)).write(any(), any());
        verify(writer, times(1)).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    /** 候选账本 mock：model 直接执行 supplier，其余记录由 Mockito 断言 */
    private CreationPipelineService.CandidateJournal mockJournal() {
        var journal = mock(CreationPipelineService.CandidateJournal.class);
        when(journal.model(anyString(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            java.util.function.Supplier<Object> call = inv.getArgument(1);
            return call.get();
        });
        return journal;
    }

    @Test
    @SuppressWarnings("unchecked")
    void candidatePersistPartialBeforeContinue() {
        var journal = mockJournal();
        stubInterruptedWrite(LONG_PARTIAL);
        stubContinueOk();

        var result = executor().writeWithRetry(context, emitter, null, null, journal, "WRITING:1:h1",
                new WriterRetryExecutor.ResumeOptions(true, "h1"));

        assertEquals(LONG_PARTIAL + "续写段", result.text());
        // 续写必须经 journal.model(node + ":CONT") 计费，且落盘 WRITING:93 先于续写
        verify(journal).model(eq("WRITING:1:h1:CONT"), any());
        InOrder order = inOrder(journal, writer);
        ArgumentCaptor<Object> artifact = ArgumentCaptor.forClass(Object.class);
        order.verify(journal).write(eq(StageCode.WRITING), eq(93), artifact.capture(),
                eq(0L), eq(LONG_PARTIAL), eq("h1"));
        order.verify(writer).continueDraft(any(), eq(LONG_PARTIAL), anyLong(), any(), any(), anyInt(), any());
        assertEquals(Map.of("text", LONG_PARTIAL, "partial", true), artifact.getValue());
    }

    @Test
    void persistFailureDoesNotMaskInterrupt() {
        var journal = mockJournal();
        org.mockito.Mockito.doThrow(new RuntimeException("db down"))
                .when(journal).write(any(), anyInt(), any(), anyLong(), any(), any());
        stubInterruptedWrite(LONG_PARTIAL);
        stubContinueOk();

        var result = executor().writeWithRetry(context, emitter, null, null, journal, "WRITING:1:h1",
                new WriterRetryExecutor.ResumeOptions(true, "h1"));

        assertEquals(LONG_PARTIAL + "续写段", result.text());
        verify(writer, times(1)).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void continueStreamHitFallsBackToRegeneration() {
        // Review Focus 6：续写中命中流式安全拦截须放弃续写，走既有截断重生成（rewrite），不返回续写稿
        StreamSafetyGate gate = new StreamSafetyGate(new SensitiveTerms(), null);
        WriterRetryExecutor exec = new WriterRetryExecutor(writer, gate);
        stubInterruptedWrite(LONG_PARTIAL);
        when(writer.continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any()))
                .thenThrow(new com.linpj.novel.create.module.creation.security.StreamSensitiveHitException(
                        java.util.List.of(new SensitiveTerms.Hit("肢解", "VIOLENCE", 0)), "他倒下了"));
        when(writer.rewrite(any(), any(), any(ReviewReport.class), anyInt(), any()))
                .thenReturn(new WriterAgent.WriteResult("截断重生成稿", 40L));

        var result = exec.writeWithRetry(context, emitter, null, null, null, null,
                new WriterRetryExecutor.ResumeOptions(true, null));

        assertEquals("截断重生成稿", result.text());
        verify(writer, times(1)).continueDraft(any(), any(), anyLong(), any(), any(), anyInt(), any());
        verify(writer, times(1)).rewrite(any(), any(), any(ReviewReport.class), anyInt(), any());
    }

    /** 候选账本最小桩：model 走接口默认实现（直接执行），其余空转。 */
    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) { }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) { return null; }
        @Override public long recordedTokens() { return 0; }
    }
}
