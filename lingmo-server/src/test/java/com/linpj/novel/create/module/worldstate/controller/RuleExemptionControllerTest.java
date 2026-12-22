package com.linpj.novel.create.module.worldstate.controller;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.worldstate.rule.RuleChecker;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;
import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BUG-02 回归：规则豁免（含保护区）是作者创作决定，非作者不得增删改查。 */
class RuleExemptionControllerTest {

    private RuleExemptionService ruleExemptionService;
    private BookOwnershipService ownership;
    private RuleChecker ruleChecker;
    private RuleExemptionController controller;

    @BeforeEach
    void setUp() {
        ruleExemptionService = mock(RuleExemptionService.class);
        ownership = mock(BookOwnershipService.class);
        ruleChecker = mock(RuleChecker.class);
        controller = new RuleExemptionController(ruleExemptionService, ownership, ruleChecker);
    }

    private RuleExemptionController.ExemptRequest request() {
        RuleExemptionController.ExemptRequest req = new RuleExemptionController.ExemptRequest();
        req.setBookId(1L);
        req.setRuleId("RC-W1");
        req.setReason("误报");
        return req;
    }

    @Test
    void exemptRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(1L);

        assertThrows(BusinessException.class, () -> controller.exempt(request()));
        verify(ruleExemptionService, never()).exempt(1L, "RC-W1", "误报");
    }

    @Test
    void exemptAllowsOwner() {
        when(ruleExemptionService.exempt(1L, "RC-W1", "误报")).thenReturn(true);

        assertEquals(Boolean.TRUE, controller.exempt(request()).getData());
    }

    @Test
    void listRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(1L);

        assertThrows(BusinessException.class, () -> controller.list(1L));
        verify(ruleExemptionService, never()).listExemptions(1L);
    }

    @Test
    void revokeRejectsNonOwner() {
        doThrow(new BusinessException(ErrorCode.FORBIDDEN_ERROR, "仅作品作者可访问创作内容"))
                .when(ownership).requireOwnedBook(1L);

        assertThrows(BusinessException.class, () -> controller.revokeByParam(1L, "RC-W1"));
        verify(ruleExemptionService, never()).revoke(1L, "RC-W1");
    }

    @Test
    void ghostBookExemptionBlockedByOwnership() {
        doThrow(new BusinessException(ErrorCode.NOT_FOUND_ERROR, "作品不存在"))
                .when(ownership).requireOwnedBook(999999999L);
        RuleExemptionController.ExemptRequest req = request();
        req.setBookId(999999999L);

        assertThrows(BusinessException.class, () -> controller.exempt(req));
        assertTrue(true);
    }
}
