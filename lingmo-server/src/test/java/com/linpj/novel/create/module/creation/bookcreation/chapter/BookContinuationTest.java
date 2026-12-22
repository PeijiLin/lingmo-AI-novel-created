package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.book.entity.CreateBook;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookContinuationTest {
    private static final Map<String, Object> EMPTY = Map.of("type", "doc",
            "content", List.of(Map.of("type", "paragraph")));

    @Test
    void 按章序识别正文前缀并忽略本次范围以外的空占位章() {
        var result = BookContinuation.inspect(List.of(
                draft(90, 3, EMPTY), draft(30, 1, "来信"), draft(20, 5, EMPTY), draft(4, 2, "回到镇上")), 2);

        assertEquals(3, result.baseline().startOrdinal());
        assertEquals(List.of(30L, 4L), result.baseline().prefix().stream().map(c -> c.draftId()).toList());
        assertEquals(List.of(90L), result.baseline().placeholders().stream().map(c -> c.draftId()).toList());
        assertEquals(List.of("来信", "回到镇上"), result.recentText().stream().map(c -> c.text()).toList());
    }

    @Test
    void 规划范围内有尚未创建的章节时仍绑定后续已占号的空章() {
        var result = BookContinuation.inspect(List.of(draft(30, 1, "来信"), draft(90, 3, EMPTY)), 2);

        assertEquals(2, result.baseline().startOrdinal());
        assertEquals(List.of(90L), result.baseline().placeholders().stream().map(c -> c.draftId()).toList());
    }

    @Test
    void 空章后已有正文时提示需先处理的章号() {
        var error = assertThrows(BusinessException.class, () -> BookContinuation.inspect(List.of(
                draft(30, 1, "来信"), draft(90, 2, EMPTY), draft(4, 3, "回到镇上")), 2));

        assertTrue(error.getMessage().contains("第 2 章"));
        assertTrue(error.getMessage().contains("第 3 章"));
    }

    private static CreateBook draft(long id, int ordinal, Object content) {
        var draft = new CreateBook();
        draft.setId(id);
        draft.setNumber(ordinal);
        draft.setContentRevision(3L);
        draft.setContent(content);
        return draft;
    }
}
