package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationRunService.Operation;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunRequest.Transition;
import com.linpj.novel.create.module.creation.pojo.BookCreationRunVo;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotSerializeTransactionException;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookCreationRunControllerTest {
    private final BookCreationRunService runs = mock(BookCreationRunService.class);
    private final BookOwnershipService ownership = mock(BookOwnershipService.class);
    private final BookCreationRunController controller = new BookCreationRunController(runs, ownership,
            mock(com.linpj.novel.create.module.creation.bookcreation.plan.BookAdoptionService.class),
            mock(com.linpj.novel.create.module.creation.bookcreation.plan.AuthorRequestService.class),
            mock(com.linpj.novel.create.module.creation.bookcreation.plan.PlanProposalService.class),
            mock(com.linpj.novel.create.module.creation.bookcreation.plan.BookVolumeReviewService.class),
            mock(com.linpj.novel.create.module.creation.bookcreation.chapter.BookContinuityService.class),
            mock(com.linpj.novel.create.module.creation.bookcreation.run.BookRunActivityService.class),
            mock(com.linpj.novel.create.module.creation.bookcreation.plan.DialogueService.class));

    @Test
    void simultaneousCommandRechecksItsReceiptInANewTransaction() {
        var request = new Transition(4L, null);
        var recorded = mock(BookCreationRunVo.Summary.class);
        when(runs.change(8L, 31L, Operation.RESUME, request))
                .thenThrow(new CannotSerializeTransactionException("concurrent update")).thenReturn(recorded);

        assertSame(recorded, controller.resume(8L, 31L, request).getData());

        verify(ownership).requireOwnedBook(8L);
        verify(runs, times(2)).change(8L, 31L, Operation.RESUME, request);
    }

    @Test
    void rejectsForeignBookBeforeLookingUpItsRun() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR)).when(ownership).requireOwnedBook(8L);
        assertThrows(BusinessException.class, () -> controller.get(8L, 31L));
        verifyNoInteractions(runs);
    }
}
