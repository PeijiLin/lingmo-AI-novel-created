package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.dto.AiChatRequest;
import com.linpj.novel.create.module.creation.entity.CreationTask;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CreationOwnershipControllerTest {
    @Test void allTaskResourcesRejectNonOwnerBeforeLoadingArtifacts() {
        BookOwnershipService ownership = mock(BookOwnershipService.class);
        CreationTaskService tasks = mock(CreationTaskService.class);
        CreationStageArtifactMapper artifacts = mock(CreationStageArtifactMapper.class);
        CreationPipelineService pipeline = mock(CreationPipelineService.class);
        CreationTask task = new CreationTask(); task.setId(3L); task.setBookId(11L);
        when(tasks.getById(3L)).thenReturn(task);
        when(ownership.requireOwnedBook(11L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));
        CreationPipelineController controller = new CreationPipelineController(pipeline, tasks,
                mock(InputGuard.class), mock(SafetyAuditService.class), mock(NodeCheckpointService.class),
                artifacts, ownership);
        for (Executable endpoint : List.<Executable>of(() -> controller.queryTask(3L),
                () -> controller.queryTaskOutline(3L), () -> controller.queryTaskDraft(3L),
                () -> controller.queryRun(3L), () -> controller.queryDrafts(3L))) {
            assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(),
                    assertThrows(BusinessException.class, endpoint).getCode());
        }
        verifyNoInteractions(artifacts, pipeline);
    }

    @Test void generationChecksPersistedBookAndChapterBeforeModelCall() {
        BookOwnershipService ownership = mock(BookOwnershipService.class);
        CreationPipelineService pipeline = mock(CreationPipelineService.class);
        InputGuard guard = mock(InputGuard.class);
        CreationPipelineController controller = new CreationPipelineController(pipeline,
                mock(CreationTaskService.class), guard, mock(SafetyAuditService.class),
                mock(NodeCheckpointService.class), mock(CreationStageArtifactMapper.class), ownership);
        AiChatRequest request = new AiChatRequest(); request.setBookId(11L);
        request.setChapterId(31L); request.setUserInput("续写");
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR)).when(ownership).requireChapterInBook(11L, 31L);
        assertThrows(BusinessException.class, () -> controller.runPipeline(request));
        assertThrows(BusinessException.class, () -> controller.submitAsyncPipeline(request));
        verifyNoInteractions(pipeline, guard);
    }
}
