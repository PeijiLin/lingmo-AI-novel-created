package com.linpj.novel.create.module.creation.controller;

import com.linpj.novel.create.module.book.service.BookOwnershipService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class BookCreationCapabilitiesControllerTest {

    @Test
    void exposesAutonomousFlagAlongsideChapterLimits() {
        var ownership = mock(BookOwnershipService.class);
        var controller = new BookCreationCapabilitiesController(ownership);

        var defaultData = controller.capabilities(38L).getData();
        verify(ownership).requireOwnedBook(38L);
        assertEquals(12, defaultData.get("maxChaptersPerRun"));
        assertEquals(30, defaultData.get("maxPlanExtension"));
        assertEquals(Boolean.FALSE, defaultData.get("autonomousEnabled"));

        ReflectionTestUtils.setField(controller, "autonomousEnabled", true);
        var enabledData = controller.capabilities(38L).getData();
        assertEquals(Boolean.TRUE, enabledData.get("autonomousEnabled"));
    }
}
