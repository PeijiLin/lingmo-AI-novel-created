package com.linpj.novel.create.pipeline;

import com.linpj.novel.create.agent.WriterAgent;
import com.linpj.novel.create.pojo.pipeline.ReviewReport;
import com.linpj.novel.create.pojo.pipeline.StageCode;
import com.linpj.novel.create.pojo.pipeline.WriterContext;
import com.linpj.novel.create.security.SensitiveTerms;
import com.linpj.novel.create.security.StreamSafetyGate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

    /** 候选账本最小桩：model 走接口默认实现（直接执行），其余空转。 */
    private static final class StubJournal implements CreationPipelineService.CandidateJournal {
        @Override public void renew() { }
        @Override public void write(StageCode stage, int round, Object artifact, long tokens, String checkedText, String resumeInputHash) { }
        @Override public CreationPipelineService.CandidateCheckpoint recover(StageCode stage, int round, String inputHash) { return null; }
        @Override public long recordedTokens() { return 0; }
    }
}
