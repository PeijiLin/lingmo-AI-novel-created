package com.linpj.novel.create.module.creation.messaging.consumer;

import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import com.linpj.novel.create.module.creation.entity.CreationTask;
import com.linpj.novel.create.module.creation.pipeline.model.AsyncCreationTaskMessage;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.messaging.producer.CreationEventProducer;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 过期 PENDING 扫描器：提交时发送丢失/进程在翻转与发送之间崩溃的任务靠它自愈（消费端 CAS 防重复执行）。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StalePendingTaskScannerTest {

    @Mock private CreationTaskService taskService;
    @Mock private CreationEventProducer producer;

    private StalePendingTaskScanner scanner;

    @BeforeEach
    void setUp() {
        scanner = new StalePendingTaskScanner(taskService, producer);
    }

    private CreationTask staleTask(long id, Object params) {
        CreationTask task = new CreationTask();
        task.setId(id);
        task.setStatus("PENDING");
        task.setTaskKind(CreationTaskKind.LEGACY_CHAPTER);
        task.setMode("STANDARD");
        task.setParams(params);
        task.setCreatedAt(new Date(System.currentTimeMillis() - 600_000));
        return task;
    }

    private Object validParams(long taskId) {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(1L);
        request.setChapterId(10L);
        request.setUserInput("写一段");
        request.setMode(CreationMode.STANDARD);
        return JsonUtil.fromJson(JsonUtil.toJson(AsyncCreationTaskMessage.of(taskId, request)), Object.class);
    }

    @SuppressWarnings("unchecked")
    private void stubQuery(List<CreationTask> tasks) {
        LambdaQueryChainWrapper<CreationTask> chain = mock(LambdaQueryChainWrapper.class);
        when(taskService.lambdaQuery()).thenReturn(chain);
        when(chain.eq(any(), any())).thenReturn(chain);
        when(chain.lt(any(), any())).thenReturn(chain);
        when(chain.orderByAsc(org.mockito.ArgumentMatchers.<com.baomidou.mybatisplus.core.toolkit.support.SFunction<CreationTask, ?>>any())).thenReturn(chain);
        when(chain.last(any(String.class))).thenReturn(chain);
        when(chain.list()).thenReturn(tasks);
    }

    @Test
    void 过期Pending任务被重投且回填taskId() {
        stubQuery(List.of(staleTask(9L, validParams(9L))));

        scanner.resendStalePendingTasks();

        ArgumentCaptor<AsyncCreationTaskMessage> captor = ArgumentCaptor.forClass(AsyncCreationTaskMessage.class);
        verify(producer, times(1)).sendCreationTask(captor.capture());
        assertEquals(9L, captor.getValue().getTaskId());
    }

    @Test
    void 参数损坏的任务跳过不中断整批() {
        stubQuery(List.of(staleTask(8L, "broken-params"), staleTask(9L, validParams(9L))));

        scanner.resendStalePendingTasks();

        verify(producer, times(1)).sendCreationTask(any());
    }

    @Test
    void 没有过期任务时不发送() {
        stubQuery(List.of());

        scanner.resendStalePendingTasks();

        verify(producer, never()).sendCreationTask(any());
    }
}
