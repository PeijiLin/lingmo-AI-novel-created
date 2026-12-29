package com.linpj.novel.create.module.book.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;
import com.linpj.novel.create.module.book.service.BookChapterService;
import com.linpj.novel.create.module.book.service.BookInfoService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.book.service.CreateBookService;
import com.linpj.novel.create.module.book.service.WorkbenchSummaryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 工作台聚合摘要端点测试：用户身份仅从当前登录态派生。 */
@ExtendWith(MockitoExtension.class)
class CreationBookControllerWorkbenchTest {

    @Mock
    private CreateBookService createBookService;
    @Mock
    private BookInfoService bookInfoService;
    @Mock
    private BookOwnershipService ownership;
    @Mock
    private BookChapterService bookChapterService;
    @Mock
    private WorkbenchSummaryService workbenchSummaryService;

    private CreationBookController controller;

    @BeforeEach
    void setUp() {
        controller = new CreationBookController(createBookService, bookInfoService, ownership, bookChapterService);
        controller.setWorkbenchSummaryService(workbenchSummaryService);
    }

    @Test
    void workbenchSummary_derivesUserIdFromOwnership_andReturnsVo() {
        WorkbenchSummaryVo expected = new WorkbenchSummaryVo(
                10L,
                List.of(new WorkbenchSummaryVo.BookSummary(
                        10L,
                        2,
                        3200L,
                        new WorkbenchSummaryVo.LatestChapter(102L, 2, "第二章", 1800,
                                Instant.parse("2026-12-29T06:00:00Z")),
                        null)));
        when(ownership.requireCurrentUser()).thenReturn(77L);
        when(workbenchSummaryService.summarizeForUser(77L)).thenReturn(expected);

        BaseResponse<WorkbenchSummaryVo> response = controller.workbenchSummary();

        assertEquals(expected, response.getData());
        verify(ownership).requireCurrentUser();
        verify(workbenchSummaryService).summarizeForUser(77L);
    }

    @Test
    void workbenchSummary_unauthenticated_throwsBeforeCallingSummaryService() {
        doThrow(new BusinessException(ErrorCode.NOT_LOGIN_ERROR, "请先登录"))
                .when(ownership).requireCurrentUser();

        BusinessException error = assertThrows(BusinessException.class, () -> controller.workbenchSummary());

        assertEquals(ErrorCode.NOT_LOGIN_ERROR.getCode(), error.getCode());
        verifyNoInteractions(workbenchSummaryService);
    }
}
