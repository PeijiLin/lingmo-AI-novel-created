package com.linpj.novel.create.module.kb.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.kb.service.CustomizeKnowledgeBaseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * BUG-01 回归：前端 FormData 字段名是 file，后端必须按 file 绑定，
 * 不能依赖编译后参数名 multipartFile（字段对不上会全量 40000）。
 */
class CustomizeKnowledgeBaseControllerTest {

    private CustomizeKnowledgeBaseService service;
    private CustomizeKnowledgeBaseController controller;

    @BeforeEach
    void setUp() {
        service = mock(CustomizeKnowledgeBaseService.class);
        controller = new CustomizeKnowledgeBaseController(service);
    }

    @Test
    void uploadFileBindsFrontendFieldNameFile() throws Exception {
        MultipartFile file = mock(MultipartFile.class);

        controller.uploadFile(file, null, 6L, null);

        verify(service).uploadFile(file, 6L);
    }

    @Test
    void uploadFileStillAcceptsLegacyMultipartFileField() throws Exception {
        MultipartFile file = mock(MultipartFile.class);

        controller.uploadFile(null, file, null, 5L);

        verify(service).uploadFile(file, 5L);
    }

    @Test
    void uploadFileWithoutAnyFilePartIsParameterError() throws Exception {
        assertThrows(BusinessException.class, () -> controller.uploadFile(null, null, 6L, null));
        verify(service, never()).uploadFile(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
    }
}
