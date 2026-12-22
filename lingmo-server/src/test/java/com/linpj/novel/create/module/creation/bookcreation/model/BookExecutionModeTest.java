package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BookExecutionModeTest {
    @Test
    void normalizesExplicitAndOmittedModes() {
        assertEquals(BookExecutionMode.WORKFLOW, BookExecutionMode.fromRequest(null));
        assertEquals(BookExecutionMode.WORKFLOW, BookExecutionMode.fromRequest("WORKFLOW"));
        assertEquals(BookExecutionMode.AUTONOMOUS, BookExecutionMode.fromRequest(" autonomous "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "AUTO", "REFINED"})
    void rejectsExplicitInvalidModes(String input) {
        var error = assertThrows(BusinessException.class, () -> BookExecutionMode.fromRequest(input));
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), error.getCode());
    }
}
