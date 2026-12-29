package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;
import com.linpj.novel.create.module.book.service.WorkbenchRunSummaryProvider;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 整书创作运行工作台摘要 SPI 实现。
 * 仅在 {@code novel.book-creation.enabled=true} 时装配，向 {@code module.book} 批量提供进行中及待采用运行进度。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class WholeBookWorkbenchSummaryProvider implements WorkbenchRunSummaryProvider {

    private final BookCreationRunMapper bookCreationRunMapper;

    public WholeBookWorkbenchSummaryProvider(BookCreationRunMapper bookCreationRunMapper) {
        this.bookCreationRunMapper = bookCreationRunMapper;
    }

    @Override
    public Map<Long, WorkbenchSummaryVo.ActiveRun> findActiveRuns(List<Long> bookIds) {
        if (bookIds == null || bookIds.isEmpty()) {
            return Map.of();
        }
        List<Long> targetBookIds = bookIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (targetBookIds.isEmpty()) {
            return Map.of();
        }
        List<BookCreationRunMapper.ActiveRunSummaryRow> rows =
                bookCreationRunMapper.summarizeActiveRunsByBookIds(targetBookIds);
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, WorkbenchSummaryVo.ActiveRun> result = new HashMap<>(rows.size());
        for (BookCreationRunMapper.ActiveRunSummaryRow row : rows) {
            if (row != null) {
                result.put(row.bookId(), new WorkbenchSummaryVo.ActiveRun(
                        row.runId(),
                        row.status(),
                        row.waitingReason(),
                        row.startOrdinal(),
                        row.endOrdinal(),
                        row.totalChapters(),
                        row.completedChapters(),
                        row.adoptedChapters(),
                        row.blockedChapters()));
            }
        }
        return result;
    }
}
