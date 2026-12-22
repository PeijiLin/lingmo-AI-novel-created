package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.creation.bookcreation.plan.BookPlanService;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookPlanControllerTest {
    @Test
    void 非作者无法读取编辑或确认作品规划() {
        var plans = mock(BookPlanService.class);
        var ownership = mock(BookOwnershipService.class);
        var controller = new BookPlanController(plans, ownership);
        when(ownership.requireOwnedBook(8L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR));

        assertThrows(BusinessException.class, () -> controller.get(8L, 32L));
        assertThrows(BusinessException.class, () -> controller.edit(8L, 32L, new BookPlanRequest.Edit(2L, null)));
        assertThrows(BusinessException.class, () -> controller.confirm(8L, 32L, new BookPlanRequest.Confirm(2L)));
        assertThrows(BusinessException.class, () -> controller.create(8L, new BookPlanRequest(null, 32L)));

        verifyNoInteractions(plans);
    }
}
