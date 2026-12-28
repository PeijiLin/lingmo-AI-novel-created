package com.linpj.novel.create.module.creation.pipeline.budget;

import com.linpj.novel.create.common.config.properties.PipelineBudgetProperties;
import com.linpj.novel.create.module.creation.pipeline.model.PipelineRequest;
import com.linpj.novel.create.module.creation.pipeline.model.StageUsage;
import com.linpj.novel.create.module.creation.pipeline.model.WriterContext;
import com.linpj.novel.create.module.creation.service.CreationTaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.linpj.novel.create.module.creation.pipeline.CreationPipelineService;

/**
 * 预算守卫（Task 8 自 CreationPipelineService 拆出的第一簇：M5-F1 预算三级链之首）。
 *
 * <p>职责单一：书级硬上限校验 + 章级预算会话开启、生成节点前置止损检查、L1+ 的
 * RAG 召回限额注入。守卫不可关闭（语义为常量），仅数值经 PipelineBudgetProperties 配置。
 * 逻辑与拆分前逐字一致，仅依赖收敛为 CreationTaskService + budgetProperties 两项。
 */
public final class BudgetGuard {

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(BudgetGuard.class);

    /** 创建任务服务 */
    private final CreationTaskService creationTaskService;
    /** 预算配置属性 */
    private final PipelineBudgetProperties budgetProperties;

    public BudgetGuard(CreationTaskService creationTaskService, PipelineBudgetProperties budgetProperties) {
        this.creationTaskService = creationTaskService;
        this.budgetProperties = budgetProperties;
    }

    /**
     * 书级预算校验 + 打开章级会话：
     * - 硬上限：该书累计 token（含 FAILED 任务）超上限 → 拒绝启动（executePipeline 兜底转 failTask，
     *   已完成的章节不受影响）；与安全层同属不可让渡域——烧穿预算前先停笔。
     * - 80% 水位：告警留痕（预算事件日志；结构化落账随 B3 checkpoint 节点留痕一起收口）。
     * - 查询容错：聚合失败按 0 处理——预算是守卫不是闸门，查询故障不拦死创作（失败率与误拦的取舍）。
     */
    public ChapterBudget openChapterBudget(PipelineRequest request, StageUsage usage, long startAt) {
        long bookTokens = 0;
        if (request.getBookId() != null) {
            try {
                bookTokens = creationTaskService.sumBookTokens(request.getBookId());
            } catch (Exception e) {
                log.warn("书级预算查询失败（按 0 处理）: bookId={}", request.getBookId());
            }
        }
        long bookMax = budgetProperties.getBook().getMaxTokens();
        if (bookMax > 0 && bookTokens > bookMax) {
            throw new BudgetExhaustedException(String.format(
                    "书级预算硬上限已耗尽: bookId=%s, 已用 %d / 上限 %d tokens——"
                            + "新章生成被拒绝（已完成章节不受影响）；续写请上调预算或重算统计",
                    request.getBookId(), bookTokens, bookMax));
        }
        if (bookMax > 0 && bookTokens > bookMax * BudgetLevel.ALERT_RATIO) {
            log.warn("书级预算接近上限（水位告警）: bookId={}, 已用 {} / {} tokens",
                    request.getBookId(), bookTokens, bookMax);
        }
        return new ChapterBudget(budgetProperties.getChapter(), usage, startAt);
    }

    /**
     * 生成节点前置检查：L4 止损——预算超限 20% 缓冲后停笔。
     * 已完成产物保留（artifact 实时落库），failTask.error 携带预算报告转人工。
     */
    public static void guardForGeneration(ChapterBudget budget, Long taskId, String node) {
        if (budget != null && budget.level().atLeast(BudgetLevel.L4)) {
            throw new BudgetExhaustedException(String.format(
                    "章级预算止损（L4）: taskId=%s, 节点=%s——停止后续生成，已完成产物已落库，转人工决策",
                    taskId, node));
        }
    }

    /**
     * L1+ 预警下 RAG 召回数减半（保底 1）。注入 WriterContext 字段而非装配器——
     * 预算是运行时状态，装配器保持账本职责单一。
     */
    public static void applyBudgetRagLimit(WriterContext context, ChapterBudget budget, int baseTopK) {
        if (context == null || budget == null) {
            return;
        }
        int limit = budget.ragTopLimit(baseTopK);
        if (limit < baseTopK) {
            context.setRagTopLimit(limit);
        }
    }
}
