package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;
import com.linpj.novel.create.module.book.service.WorkbenchRunSummaryProvider;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 整书工作台运行摘要提供者单元测试。 */
@ExtendWith(MockitoExtension.class)
class WholeBookWorkbenchSummaryProviderTest {

    @Mock
    private BookCreationRunMapper bookCreationRunMapper;

    @Test
    void emptyOrNullBookIds_returnsEmptyMap_withoutQueryingMapper() {
        WholeBookWorkbenchSummaryProvider provider = new WholeBookWorkbenchSummaryProvider(bookCreationRunMapper);

        assertEquals(Map.of(), provider.findActiveRuns(null));
        assertEquals(Map.of(), provider.findActiveRuns(List.of()));
        assertEquals(Map.of(), provider.findActiveRuns(Collections.singletonList(null)));
        verifyNoInteractions(bookCreationRunMapper);
    }

    @Test
    void mapsActiveAndUnadoptedReadyRuns_withAccurateChapterCounts() {
        WholeBookWorkbenchSummaryProvider provider = new WholeBookWorkbenchSummaryProvider(bookCreationRunMapper);
        List<Long> inputIds = Arrays.asList(10L, 20L, 30L, 20L, null);
        List<Long> normalizedIds = List.of(10L, 20L, 30L);

        when(bookCreationRunMapper.summarizeActiveRunsByBookIds(normalizedIds)).thenReturn(List.of(
                new BookCreationRunMapper.ActiveRunSummaryRow(
                        10L, 101L, "RUNNING", null, 1, 10, 10, 4, 2, 0),
                new BookCreationRunMapper.ActiveRunSummaryRow(
                        20L, 202L, "NEEDS_ATTENTION", "AUTHOR_CONFIRM", 1, 8, 8, 3, 1, 2),
                new BookCreationRunMapper.ActiveRunSummaryRow(
                        30L, 303L, "READY", null, 1, 6, 6, 6, 4, 0)
        ));

        Map<Long, WorkbenchSummaryVo.ActiveRun> result = provider.findActiveRuns(inputIds);

        assertEquals(3, result.size());
        assertEquals(
                new WorkbenchSummaryVo.ActiveRun(101L, "RUNNING", null, 1, 10, 10, 4, 2, 0),
                result.get(10L));
        assertEquals(
                new WorkbenchSummaryVo.ActiveRun(202L, "NEEDS_ATTENTION", "AUTHOR_CONFIRM", 1, 8, 8, 3, 1, 2),
                result.get(20L));
        assertEquals(
                new WorkbenchSummaryVo.ActiveRun(303L, "READY", null, 1, 6, 6, 6, 4, 0),
                result.get(30L));
        verify(bookCreationRunMapper, times(1)).summarizeActiveRunsByBookIds(normalizedIds);
    }

    @Test
    void nullRowsFromMapper_returnsEmptyMapSafely() {
        WholeBookWorkbenchSummaryProvider provider = new WholeBookWorkbenchSummaryProvider(bookCreationRunMapper);
        when(bookCreationRunMapper.summarizeActiveRunsByBookIds(List.of(10L))).thenReturn(null);

        Map<Long, WorkbenchSummaryVo.ActiveRun> result = provider.findActiveRuns(List.of(10L));

        assertEquals(Map.of(), result);
        verify(bookCreationRunMapper, times(1)).summarizeActiveRunsByBookIds(List.of(10L));
    }

    @Test
    void providerHasComponentAndConditionalOnPropertyAnnotations() {
        assertTrue(WorkbenchRunSummaryProvider.class.isAssignableFrom(WholeBookWorkbenchSummaryProvider.class));
        Component component = WholeBookWorkbenchSummaryProvider.class.getAnnotation(Component.class);
        assertNotNull(component, "WholeBookWorkbenchSummaryProvider 必须声明 @Component");

        ConditionalOnProperty conditional =
                WholeBookWorkbenchSummaryProvider.class.getAnnotation(ConditionalOnProperty.class);
        assertNotNull(conditional, "WholeBookWorkbenchSummaryProvider 必须声明 @ConditionalOnProperty");
        assertEquals(List.of("novel.book-creation.enabled"), Arrays.asList(conditional.name()));
        assertEquals("true", conditional.havingValue());
    }
}
