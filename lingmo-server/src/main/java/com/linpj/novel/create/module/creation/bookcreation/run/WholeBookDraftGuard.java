package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.utils.JsonUtil;
import com.linpj.novel.create.module.book.service.BookDraftGuard;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.mapper.BookCreationRunMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 整书创作模块的章节草稿修改守卫：
 * 草稿一旦被活跃整书任务的续写基线（baseline.prefix）冻结引用，修改会使其
 * 候选输入快照与任务基线失效，必须在保存前拦截并给出可执行的恢复指引。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class WholeBookDraftGuard implements BookDraftGuard {

    /** 整书运行数据访问接口 */
    private final BookCreationRunMapper runs;

    public WholeBookDraftGuard(BookCreationRunMapper runs) {
        this.runs = runs;
    }

    @Override
    public String blockReason(long bookId, long draftId) {
        if (bookId <= 0 || draftId <= 0) {
            return null;
        }
        for (var run : runs.frozenRuns(bookId)) {
            BookContinuationBaseline baseline;
            try {
                baseline = JsonUtil.fromJson(run.baseline(), BookContinuationBaseline.class);
            } catch (RuntimeException e) {
                baseline = null;
            }
            if (baseline == null || baseline.prefix() == null) {
                continue;
            }
            for (var ref : baseline.prefix()) {
                if (ref != null && ref.draftId() == draftId) {
                    return "第 " + ref.ordinal() + " 章被整书任务 #" + run.id()
                            + " 的续写基线冻结引用，修改会使该任务的候选快照与基线失效。"
                            + "请先在整书创作中「基于最新正文重建任务」或取消该任务后再保存。";
                }
            }
        }
        return null;
    }
}
