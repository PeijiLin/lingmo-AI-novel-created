package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.entity.CreationStageArtifact;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 阶段产物落库簇（Task 8 自 CreationPipelineService 拆出）：空产物跳过（JSONB NOT NULL）、
 * 落库前剥离内部标记（纯字符串与 Map.text 两形态）、token 钳制、落库/读回故障静默降级。
 */
class StageArtifactStoreTest {

    private final CreationStageArtifactMapper mapper = mock(CreationStageArtifactMapper.class);
    private final StageArtifactStore store = new StageArtifactStore(mapper);

    @Test
    void saveSkipsNullArtifact() {
        store.saveArtifact(1L, StageCode.WRITING, 1, null, 100);
        verify(mapper, never()).insert(any(CreationStageArtifact.class));
    }

    @Test
    void saveCleansStringArtifactAndClampsTokens() {
        store.saveArtifact(5L, StageCode.WRITING, 2, "正文<!--plot: 伏笔-->收尾", Long.MAX_VALUE);

        ArgumentCaptor<CreationStageArtifact> captor = ArgumentCaptor.forClass(CreationStageArtifact.class);
        verify(mapper).insert(captor.capture());
        CreationStageArtifact record = captor.getValue();
        assertEquals(5L, record.getTaskId());
        assertEquals("WRITING", record.getStage());
        assertEquals(2, record.getRound());
        assertEquals(Integer.MAX_VALUE, record.getTokens());
        assertEquals(0L, record.getElapsedMs());
        assertEquals("正文收尾", record.getArtifact(), "内部标记必须在落库前剥离");
    }

    @Test
    void saveCleansMapTextCopyWithoutMutatingOriginal() {
        Map<Object, Object> original = new LinkedHashMap<>();
        original.put("text", "稿<!--plot: x-->毕");
        original.put("variant", 1);

        store.saveArtifact(5L, StageCode.WRITING, 1, original, 42);

        ArgumentCaptor<CreationStageArtifact> captor = ArgumentCaptor.forClass(CreationStageArtifact.class);
        verify(mapper).insert(captor.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> saved = (Map<String, Object>) captor.getValue().getArtifact();
        assertEquals("稿毕", saved.get("text"));
        assertEquals(1, saved.get("variant"));
        assertEquals("稿<!--plot: x-->毕", original.get("text"), "原 Map 不得被修改");
    }

    @Test
    void savePassesThroughOtherArtifactShapesUnchanged() {
        Object payload = new ReviewReport();
        store.saveArtifact(5L, StageCode.CRITIC, 1, payload, 7);

        ArgumentCaptor<CreationStageArtifact> captor = ArgumentCaptor.forClass(CreationStageArtifact.class);
        verify(mapper).insert(captor.capture());
        assertSame(payload, captor.getValue().getArtifact());
    }

    @Test
    void saveSwallowsMapperFailure() {
        doThrow(new RuntimeException("db down")).when(mapper).insert(any(CreationStageArtifact.class));
        assertDoesNotThrow(() -> store.saveArtifact(5L, StageCode.WRITING, 1, "正文", 1));
    }

    @Test
    void loadArtifactTextReadsBothShapesAndDegradesOnFailure() {
        CreationStageArtifact mapRecord = new CreationStageArtifact();
        mapRecord.setArtifact(Map.of("text", "Map正文"));
        when(mapper.selectOne(any())).thenReturn(mapRecord);
        assertEquals("Map正文", store.loadArtifactText(5L, StageCode.WRITING, 1));

        CreationStageArtifact stringRecord = new CreationStageArtifact();
        stringRecord.setArtifact("纯字符串正文");
        when(mapper.selectOne(any())).thenReturn(stringRecord);
        assertEquals("纯字符串正文", store.loadArtifactText(5L, StageCode.WRITING, 1));

        CreationStageArtifact blankRecord = new CreationStageArtifact();
        blankRecord.setArtifact("  ");
        when(mapper.selectOne(any())).thenReturn(blankRecord);
        assertNull(store.loadArtifactText(5L, StageCode.WRITING, 1));

        when(mapper.selectOne(any())).thenThrow(new RuntimeException("db down"));
        assertNull(store.loadArtifactText(5L, StageCode.WRITING, 1));
    }
}
