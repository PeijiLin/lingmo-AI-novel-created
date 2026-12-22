package com.linpj.novel.create.module.creation.pojo;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest;
import com.linpj.novel.create.module.creation.pojo.BookAdoptionRequest.Selection;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BookAdoptionRequestTest {
    private final UUID key = UUID.randomUUID();

    @Test
    void rejectsPartialTargetIdentityAndDuplicateChapters() {
        assertThrows(BusinessException.class, () -> new BookAdoptionRequest(1, List.of(
                new Selection(key, 81, 1, 22L, null))).validate());
        var chapter = new Selection(key, 81, 1, null, null);
        assertThrows(BusinessException.class, () -> new BookAdoptionRequest(1, List.of(chapter, chapter)).validate());
    }
}
