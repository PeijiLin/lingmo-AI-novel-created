package com.linpj.novel.create.bookcreation;

import com.linpj.novel.create.pojo.dto.BookPlanRequest;
import com.linpj.novel.create.pojo.pipeline.BookPlanContent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookPlanValidatorTest {
    private static final BookPlanRequest.Intent INTENT = new BookPlanRequest.Intent(
            "调查旧案", 5000, 2, 2500, "第三人称", "悬疑", List.of("林舟"), List.of("结尾前不公开真相"));

    @Test
    void 可确认的规划具备主线结局和完整章节目标() {
        var content = new BookPlanContent("找出寄信人", List.of("林舟学会信任证人"), "找到证词",
                List.of(chapter(2500), chapter(2500)));

        assertTrue(BookPlanValidator.issues(INTENT, content).isEmpty());
    }

    @Test
    void 章节字数与作者总目标不一致时需要修正() {
        var content = new BookPlanContent("找出寄信人", List.of("林舟学会信任证人"), "找到证词",
                List.of(chapter(2500), chapter(1500)));

        assertEquals(List.of("章节目标合计 4000 字，作品目标为 5000 字"),
                BookPlanValidator.issues(INTENT, content));
    }

    private static BookPlanContent.ChapterCard chapter(int words) {
        return new BookPlanContent.ChapterCard(UUID.randomUUID(), "旧车站", "寻找证人", "证人改口", words, null);
    }
}
