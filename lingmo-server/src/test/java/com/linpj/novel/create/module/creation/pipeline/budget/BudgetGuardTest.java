package com.linpj.novel.create.module.creation.pipeline.budget;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 预算守卫簇（自 CreationPipelineService 拆出，Task 8）：书级硬上限拒绝启动、
 * 聚合查询失败按 0 容错、L4 止损抛错、L1+ 时 RAG 召回减半——语义与拆分前一致。
 */
class BudgetGuardTest {

    private PipelineBudgetProperties propertiesWithBookMax(long bookMax) {
        PipelineBudgetProperties props = new PipelineBudgetProperties();
        props.getBook().setMaxTokens(bookMax);
        props.getChapter().setMaxElapsedMs(0); // 禁用墙钟维，档位只由 token 决定（稳定）
        return props;
    }

    private PipelineRequest requestForBook(Long bookId) {
        PipelineRequest request = new PipelineRequest();
        request.setBookId(bookId);
        return request;
    }

    @Test
    void openRejectsWhenBookBudgetExhausted() {
        CreationTaskService taskService = mock(CreationTaskService.class);
        when(taskService.sumBookTokens(7L)).thenReturn(101L);
        BudgetGuard guard = new BudgetGuard(taskService, propertiesWithBookMax(100));

        BudgetExhaustedException e = assertThrows(BudgetExhaustedException.class,
                () -> guard.openChapterBudget(requestForBook(7L), new StageUsage(), System.currentTimeMillis()));
        assertTrue(e.getMessage().contains("书级预算硬上限"));
    }

    @Test
    void openToleratesBookTokenQueryFailureAsZero() {
        CreationTaskService taskService = mock(CreationTaskService.class);
        when(taskService.sumBookTokens(7L)).thenThrow(new RuntimeException("db down"));
        BudgetGuard guard = new BudgetGuard(taskService, propertiesWithBookMax(100));

        ChapterBudget budget = guard.openChapterBudget(requestForBook(7L), new StageUsage(), System.currentTimeMillis());
        assertNotNull(budget);
        assertEquals(BudgetLevel.L0, budget.level());
    }

    @Test
    void guardForGenerationThrowsAtL4() {
        PipelineBudgetProperties props = propertiesWithBookMax(0);
        props.getChapter().setMaxTokens(100);
        StageUsage usage = new StageUsage();
        usage.addTokens(121); // >120% → L4
        ChapterBudget budget = new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());

        BudgetExhaustedException e = assertThrows(BudgetExhaustedException.class,
                () -> BudgetGuard.guardForGeneration(budget, 42L, "写作"));
        assertTrue(e.getMessage().contains("L4"));
    }

    @Test
    void applyBudgetRagLimitHalvesAtL1() {
        PipelineBudgetProperties props = propertiesWithBookMax(0);
        props.getChapter().setMaxTokens(100);
        StageUsage usage = new StageUsage();
        usage.addTokens(85); // >80% → L1，召回减半 4→2
        ChapterBudget budget = new ChapterBudget(props.getChapter(), usage, System.currentTimeMillis());
        WriterContext context = new WriterContext();

        BudgetGuard.applyBudgetRagLimit(context, budget, 4);

        assertEquals(2, context.getRagTopLimit());
    }
}
