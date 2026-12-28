package com.linpj.novel.create.module.creation.bookcreation.director;

import com.linpj.novel.create.common.config.properties.BookDirectorProperties;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper;
import com.linpj.novel.create.module.creation.mapper.BookDirectorDecisionMapper.Row;
import com.linpj.novel.create.module.creation.mapper.BookModelCallMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot;

/**
 * A5 无进展与预算熔断：从持久账本推导，恢复/换租约/切模式都不重置。
 *
 * <ul>
 *   <li>连续失败 2 次（FAILED/REJECTED）→ 待处理；</li>
 *   <li>相同动作签名（动作+目标+载荷）连续 3 次 → 待处理；</li>
 *   <li>导演累计 token 达到上限（配置 &gt; 0 时）→ 待处理。</li>
 * </ul>
 *
 * OBSOLETE 只算审计，不参与动作签名序列。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookDirectorProgressService {
    /** FAILURELIMIT */
    static final int FAILURE_LIMIT = 2;
    /** REPEATLIMIT */
    static final int REPEAT_LIMIT = 3;

    /** 决策 */
    private final BookDirectorDecisionMapper decisions;
    /** 调用 */
    private final BookModelCallMapper calls;
    /** 配置属性 */
    private final BookDirectorProperties properties;

    public BookDirectorProgressService(BookDirectorDecisionMapper decisions, BookModelCallMapper calls,
                                       BookDirectorProperties properties) {
        this.decisions = decisions;
        this.calls = calls;
        this.properties = properties;
    }

    /** @return 熔断原因；null = 可继续 */
    public String violation(long runId) {
        List<Row> recent = decisions.listByRun(runId, FAILURE_LIMIT + REPEAT_LIMIT + 2);
        int failures = 0;
        for (Row row : recent) {
            if (!List.of("FAILED", "REJECTED").contains(row.status())) {
                break;
            }
            failures++;
        }
        if (failures >= FAILURE_LIMIT) {
            return "连续失败 " + failures + " 次，已转待处理";
        }
        var effective = recent.stream().filter(row -> !"OBSOLETE".equals(row.status()))
                .limit(REPEAT_LIMIT).toList();
        if (effective.size() == REPEAT_LIMIT
                && effective.stream().map(BookDirectorProgressService::signature).distinct().count() == 1) {
            return "相同动作连续 " + REPEAT_LIMIT + " 次无进展，已转待处理";
        }
        long cap = properties.getMaxTokensPerRun();
        if (cap > 0 && calls.directorUsage(runId) >= cap) {
            return "导演预算已用尽，已转待处理";
        }
        return null;
    }

    /** 签名 */
    static String signature(Row row) {
        return row.action() + "|" + Objects.toString(row.targetChapterKey(), "") + "|"
                + BookCreationSnapshot.fingerprint(Objects.toString(row.payload(), "null"));
    }
}
