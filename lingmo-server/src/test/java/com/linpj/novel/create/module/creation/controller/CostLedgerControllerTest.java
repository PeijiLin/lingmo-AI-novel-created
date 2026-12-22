package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import com.linpj.novel.create.module.creation.service.CostLedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BUG-02 回归：成本账本是作者私有数据，非作者不得读取或导出。 */
class CostLedgerControllerTest {

    private CostLedgerService costLedgerService;
    private BookOwnershipService ownership;
    private CostLedgerController controller;

    @BeforeEach
    void setUp() {
        costLedgerService = mock(CostLedgerService.class);
        ownership = mock(BookOwnershipService.class);
        controller = new CostLedgerController(costLedgerService, ownership);
    }

    @Test
    void summaryRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(1L);

        assertThrows(BusinessException.class, () -> controller.summary(1L));
        verify(costLedgerService, never()).summarizeByBook(1L);
    }

    @Test
    void exportRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(1L);

        assertThrows(BusinessException.class, () -> controller.export(1L));
        verify(costLedgerService, never()).summarizeByBook(1L);
    }

    @Test
    void summaryAllowsOwner() {
        when(costLedgerService.summarizeByBook(1L)).thenReturn(List.of());

        assertEquals(200, controller.summary(1L).getCode());
        ResponseEntity<byte[]> exported = controller.export(1L);
        assertEquals(200, exported.getStatusCode().value());
    }
}
