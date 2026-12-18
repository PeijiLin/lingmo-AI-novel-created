package com.linpj.novel.create.controller;

import com.linpj.novel.create.bookcreation.BookCreationRunService;
import com.linpj.novel.create.bookcreation.BookCreationRunService.Operation;
import com.linpj.novel.create.exception.BusinessException;
import com.linpj.novel.create.exception.ErrorCode;
import com.linpj.novel.create.pojo.dto.BookCreationRunRequest.Transition;
import com.linpj.novel.create.pojo.vo.BookCreationRunVo;
import com.linpj.novel.create.service.BookOwnershipService;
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
            mock(com.linpj.novel.create.bookcreation.BookAdoptionService.class),
            mock(com.linpj.novel.create.bookcreation.AuthorRequestService.class),
            mock(com.linpj.novel.create.bookcreation.PlanProposalService.class),
            mock(com.linpj.novel.create.bookcreation.BookVolumeReviewService.class),
            mock(com.linpj.novel.create.bookcreation.BookContinuityService.class),
            mock(com.linpj.novel.create.bookcreation.BookRunActivityService.class),
            mock(com.linpj.novel.create.bookcreation.DialogueService.class));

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
