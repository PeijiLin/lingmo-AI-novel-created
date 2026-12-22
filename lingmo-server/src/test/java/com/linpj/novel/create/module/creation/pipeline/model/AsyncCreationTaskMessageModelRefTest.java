package com.linpj.novel.create.module.creation.pipeline.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AsyncCreationTaskMessageModelRefTest {

    @Test
    void snapshotRoundTripsThroughMessage() {
        var request = new PipelineRequest();
        request.setBookId(7L);
        request.setMode(CreationMode.PRECISE);
        request.setUserId(42L);
        request.setModelRef(new ModelRef(42L, CreationMode.PRECISE, 5L, 2, "user-model-x"));

        var restored = AsyncCreationTaskMessage.of(99L, request).toRequest();

        assertEquals(42L, restored.getUserId());
        assertNotNull(restored.getModelRef());
        assertEquals(5L, restored.getModelRef().configId());
        assertEquals(2, restored.getModelRef().configVersion());
        assertEquals("user-model-x", restored.getModelRef().modelName());
        assertFalse(restored.getModelRef().isPlatform());
    }

    @Test
    void withoutConfigSnapshotRefStaysNullButUserIdCarries() {
        var request = new PipelineRequest();
        request.setBookId(7L);
        request.setMode(CreationMode.FAST);
        request.setUserId(42L);

        var restored = AsyncCreationTaskMessage.of(1L, request).toRequest();

        assertEquals(42L, restored.getUserId());
        assertNull(restored.getModelRef(), "无配置快照时由消费端入口重新求快照（字段缺席）");
    }

    @Test
    void platformSnapshotSurvivesRoundTripInsteadOfBeingResnapshotted() {
        var request = new PipelineRequest();
        request.setBookId(7L);
        request.setMode(CreationMode.FAST);
        request.setUserId(42L);
        request.setModelRef(ModelRef.platform(42L, CreationMode.FAST));

        var restored = AsyncCreationTaskMessage.of(3L, request).toRequest();

        assertNotNull(restored.getModelRef(),
                "提交时定版的平台引用经消息恢复后必须仍是平台引用（消费端不得按当时配置重拍）");
        assertTrue(restored.getModelRef().isPlatform());
    }

    @Test
    void pipelineRequestFromDoesNotCopyUserIdentityFromFrontendRequest() {
        var frontend = new com.linpj.novel.create.module.creation.pojo.AiChatRequest();
        frontend.setBookId(7L);
        var request = PipelineRequest.from(frontend);
        assertNull(request.getUserId(), "前端请求体不得注入用户身份（服务端登录态盖章）");
        assertNull(request.getModelRef());
    }
}
