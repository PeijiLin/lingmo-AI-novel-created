package com.linpj.novel.create.module.creation.pipeline.stage;

import com.linpj.novel.create.module.creation.agent.context.ContextLayer;
import com.linpj.novel.create.module.creation.agent.context.PromptAssembler;
import com.linpj.novel.create.module.creation.agent.context.PromptSection;
import com.linpj.novel.create.module.creation.mapper.CreationStageArtifactMapper;
import com.linpj.novel.create.module.creation.entity.CreationStageArtifact;
import com.linpj.novel.create.module.creation.pipeline.model.StageCode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Manifest 落盘测试（P1 Task 4）：CONTEXT 产物入 creation_stage_artifact（无 DDL），
 * inputFingerprint=systemHash；落盘故障静默绝不阻断生成。
 */
class PromptManifestPersistenceTest {

    /** 构造一份真实装配清单 */
    private com.linpj.novel.create.module.creation.agent.context.PromptManifest sampleManifest() {
        var assembled = new PromptAssembler().assemble("writer", List.of(
                new PromptSection("book.world", ContextLayer.L1_BOOK, PromptSection.Target.SYSTEM,
                        PromptSection.Role.REQUIRED, 70, "【世界观设定】\n架空都市\n\n")));
        return assembled.manifest();
    }

    @Test
    void saveManifestWritesContextArtifact() {
        var mapper = mock(CreationStageArtifactMapper.class);
        java.util.List<CreationStageArtifact> saved = new java.util.ArrayList<>();
        when(mapper.insert(any(CreationStageArtifact.class))).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return 1;
        });
        var store = new StageArtifactStore(mapper);
        var manifest = sampleManifest();

        store.saveManifest(42L, "writer", 1, manifest);

        var record = saved.get(0);
        assertEquals(42L, record.getTaskId());
        assertEquals(StageCode.CONTEXT.name(), record.getStage());
        assertEquals(1, record.getRound());
        assertEquals(manifest.systemHash(), record.getInputFingerprint());
        assertEquals(manifest.inputTokensEst(), record.getTokens());
        assertTrue(record.getArtifact() instanceof Map, "manifest 产物应为结构化 Map");
        @SuppressWarnings("unchecked")
        Map<String, Object> artifact = (Map<String, Object>) record.getArtifact();
        assertEquals("writer", artifact.get("agent"));
        assertEquals("v2-p1", artifact.get("promptVersion"));
        assertNotNull(artifact.get("sections"));
    }

    @Test
    void saveManifestFailureIsSilent() {
        var mapper = mock(CreationStageArtifactMapper.class);
        doThrow(new RuntimeException("db down")).when(mapper).insert(any(CreationStageArtifact.class));
        var store = new StageArtifactStore(mapper);

        // 不抛异常即通过：manifest 是旁路观测，绝不反向中断管道
        store.saveManifest(42L, "critic", 1, sampleManifest());
    }
}
