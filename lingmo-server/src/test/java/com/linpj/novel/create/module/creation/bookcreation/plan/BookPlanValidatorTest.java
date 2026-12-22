package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookPlanValidatorTest {
    private static final BookPlanRequest.Intent INTENT = new BookPlanRequest.Intent(
            "调查旧案", 5000, 2, 2500, "第三人称", "悬疑", List.of("林舟"), List.of("结尾前不公开真相"));

    @Test
    void 空意图在服务端被拒绝() {
        // DEF-06：故事简介/目标字数缺失必须 40000 拒绝——空意图不得创建任务、不得消耗模型调用
        var blankSynopsis = new BookPlanRequest.Intent("   ", 5000, 2, 2500, null, null, null, null, null);
        var noWords = new BookPlanRequest.Intent("旧案", 0, 2, 2500, null, null, null, null, null);
        assertEquals(40000, assertThrows(BusinessException.class,
                () -> BookPlanValidator.normalize(blankSynopsis)).getCode());
        assertEquals(40000, assertThrows(BusinessException.class,
                () -> BookPlanValidator.normalize(noWords)).getCode());
        assertEquals(40000, assertThrows(BusinessException.class,
                () -> BookPlanValidator.normalize(null)).getCode());
    }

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

    @Test
    void 提档质量档只允许精修或精确() {
        var promoted = new BookPlanContent("找出寄信人", List.of("林舟学会信任证人"), "找到证词",
                List.of(chapter(2500).withQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.REFINED),
                        chapter(2500).withQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.PRECISE)));
        assertTrue(BookPlanValidator.issues(INTENT, promoted).isEmpty());

        var fast = new BookPlanContent("找出寄信人", List.of("林舟学会信任证人"), "找到证词",
                List.of(chapter(2500).withQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.FAST),
                        chapter(2500)));
        assertEquals(List.of("第 1 张章卡质量档只能为标准（不填）、精修或精确"),
                BookPlanValidator.issues(INTENT, fast));
    }

    @Test
    void 未指定分卷时按单卷处理() {
        assertEquals(List.of(2), BookPlanValidator.normalize(INTENT).volumeChapterCounts());
    }

    @Test
    void 分卷章数合计必须等于计划章数() {
        var mismatched = new BookPlanRequest.Intent("调查旧案", 5000, 2, 2500, null, null, null, null, List.of(1));
        var tooLarge = new BookPlanRequest.Intent("调查旧案", 5000, 40, 125, null, null, null, null, List.of(40));

        assertThrows(BusinessException.class, () -> BookPlanValidator.normalize(mismatched));
        assertThrows(BusinessException.class, () -> BookPlanValidator.normalize(tooLarge));
        assertEquals(List.of(1, 1), BookPlanValidator.normalize(new BookPlanRequest.Intent(
                "调查旧案", 5000, 2, 2500, null, null, null, null, List.of(1, 1))).volumeChapterCounts());
    }

    @Test
    void 卷区间不连续覆盖时不可确认() {
        var volumes = List.of(
                new BookPlanContent.VolumeSummary(UUID.randomUUID(), 1, 1, 1, null, null, null, null, null, "SUMMARY"),
                new BookPlanContent.VolumeSummary(UUID.randomUUID(), 2, 3, 3, null, null, null, null, null, "SUMMARY"));
        var content = new BookPlanContent("找出寄信人", List.of("林舟学会信任证人"), "找到证词", volumes,
                List.of(chapter(2500), chapter(2500)));

        assertEquals(List.of("分卷区间必须连续覆盖全部章节"), BookPlanValidator.issues(INTENT, content));
    }

    private static BookPlanContent.ChapterCard chapter(int words) {
        return new BookPlanContent.ChapterCard(UUID.randomUUID(), "旧车站", "寻找证人", "证人改口", words, null);
    }
}
