package com.linpj.novel.create.module.creation.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.creation.pojo.CreationStageArtifact;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.creation.pojo.CreationTask;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineFinalResult;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.PrecheckVerdict;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import com.linpj.novel.create.module.worldstate.service.NodeCheckpointService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S2：预览入口校验 + 大纲产物读取端点 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CreationPipelineControllerS2Test {

    @Mock private CreationPipelineService pipelineService;
    @Mock private CreationTaskService creationTaskService;
    @Mock private InputGuard inputGuard;
    @Mock private SafetyAuditService safetyAuditService;
    @Mock private NodeCheckpointService checkpointService;
    @Mock private CreationStageArtifactMapper artifactMapper;
    @Mock private BookOwnershipService ownership;

    private CreationPipelineController controller;

    @BeforeAll
    static void initEntityMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                CreationStageArtifact.class);
    }

    @BeforeEach
    void setUp() {
        controller = new CreationPipelineController(pipelineService, creationTaskService,
                inputGuard, safetyAuditService, checkpointService, artifactMapper, ownership);
        when(ownership.requireOwnedBook(any())).thenReturn(new BookInfo());
        when(inputGuard.precheck(any())).thenReturn(PrecheckVerdict.pass());
    }

    private AiChatRequest request(boolean preview) {
        AiChatRequest req = new AiChatRequest();
        req.setBookId(1L);
        req.setPreview(preview);
        return req;
    }

    @Test
    void 预览允许空想法并补默认意图() {
        AiChatRequest req = request(true);
        assertDoesNotThrow(() -> controller.runPipeline(req));

        ArgumentCaptor<PipelineRequest> captor = ArgumentCaptor.forClass(PipelineRequest.class);
        verify(pipelineService).run(captor.capture());
        assertFalse(captor.getValue().getUserInput().isBlank());
        assertEquals(true, captor.getValue().isPreview());
    }

    @Test
    void 非预览空想法仍被拒绝() {
        assertThrows(BusinessException.class, () -> controller.runPipeline(request(false)));
    }

    @Test
    void 异步入口忽略preview标记() {
        AiChatRequest req = request(true);
        req.setUserInput("写一段夜色");
        when(pipelineService.submitAsyncTask(any())).thenReturn(9L);

        assertEquals(9L, controller.submitAsyncPipeline(req).getData());
        assertEquals(false, req.getPreview());
        ArgumentCaptor<PipelineRequest> captor = ArgumentCaptor.forClass(PipelineRequest.class);
        verify(pipelineService).submitAsyncTask(captor.capture());
        assertFalse(captor.getValue().isPreview());
    }

    @Test
    void 取消端点校验归属并透传取消结果() {
        CreationTask task = new CreationTask();
        task.setId(9L);
        task.setBookId(1L);
        task.setStatus("RUNNING");
        when(creationTaskService.getById(9L)).thenReturn(task);
        when(creationTaskService.requestCancel(9L)).thenReturn(true);

        assertEquals(true, controller.cancelTask(9L).getData());
        verify(creationTaskService).requestCancel(9L);
        verify(ownership).requireOwnedBook(1L);
    }

    @Test
    void 取消已终态任务返回false() {
        CreationTask task = new CreationTask();
        task.setId(9L);
        task.setStatus("COMPLETED");
        when(creationTaskService.getById(9L)).thenReturn(task);
        when(creationTaskService.requestCancel(9L)).thenReturn(false);

        assertEquals(false, controller.cancelTask(9L).getData());
    }

    @Test
    void 大纲端点从PLANNING产物读回章名与简介() {
        CreationTask task = new CreationTask();
        task.setId(9L);
        when(creationTaskService.getById(9L)).thenReturn(task);
        CreationStageArtifact artifact = new CreationStageArtifact();
        artifact.setTaskId(9L);
        artifact.setStage("PLANNING");
        artifact.setRound(1);
        artifact.setArtifact(Map.of("chapterTitle", "雪夜", "synopsis", "铸钟坊重开炉"));
        when(artifactMapper.selectOne(any())).thenReturn(artifact);

        BaseResponse<ChapterOutline> response = controller.queryTaskOutline(9L);
        assertEquals("雪夜", response.getData().getChapterTitle());
        assertEquals("铸钟坊重开炉", response.getData().getSynopsis());
    }

    @Test
    void 无大纲产物时端点抛404由前端降级() {
        CreationTask task = new CreationTask();
        task.setId(9L);
        when(creationTaskService.getById(9L)).thenReturn(task);

        assertThrows(BusinessException.class, () -> controller.queryTaskOutline(9L));
    }

    @Test
    void 终稿端点取最新POLISHING产物并剥离内部标记() {
        CreationTask task = new CreationTask();
        task.setId(9L);
        task.setStatus("COMPLETED");
        when(creationTaskService.getById(9L)).thenReturn(task);

        CreationStageArtifact writing = new CreationStageArtifact();
        writing.setTaskId(9L);
        writing.setStage("WRITING");
        writing.setRound(1);
        writing.setArtifact(Map.of("text", "旧稿"));
        CreationStageArtifact polishing = new CreationStageArtifact();
        polishing.setTaskId(9L);
        polishing.setStage("POLISHING");
        polishing.setRound(1);
        polishing.setArtifact(Map.of("text", "正文<!--plot: 伏笔 -->尾"));
        when(artifactMapper.selectList(any())).thenReturn(List.of(writing, polishing));

        BaseResponse<Map<String, Object>> response = controller.queryTaskDraft(9L);

        assertEquals("正文尾", response.getData().get("text"));
        assertEquals("POLISHING", response.getData().get("stage"));
    }

    @Test
    void draftEndpointReturnsTheCommittedSelectionWithoutReadingStageArtifacts() {
        CreationTask task = new CreationTask();
        task.setId(9L);
        task.setStatus("COMPLETED");
        when(creationTaskService.getById(9L)).thenReturn(task);
        when(creationTaskService.findChapterResult(9L)).thenReturn(new PipelineFinalResult(
                "选中的原稿", "WRITING", 2, null, PipelineFinalResult.SafetyDisposition.PASSED));

        Map<String, Object> draft = controller.queryTaskDraft(9L).getData();

        assertEquals("选中的原稿", draft.get("text"));
        assertEquals("WRITING", draft.get("stage"));
        assertEquals(2, draft.get("round"));
        org.mockito.Mockito.verifyNoInteractions(artifactMapper);
    }
}
