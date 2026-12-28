package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.linpj.novel.create.module.creation.agent.BookVolumePlannerAgent;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumePlanContent;
import com.linpj.novel.create.module.creation.bookcreation.model.VolumePlanningContext;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseHeartbeat;
import com.linpj.novel.create.module.creation.bookcreation.run.BookLeaseLost;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelCalls;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelFailure;
import com.linpj.novel.create.module.creation.bookcreation.model.BookModelRefResolver;

/**
 * L1 卷细化 worker：领取规划级执行任务 → 读取当前卷 → 模型细化 → 写回规划修订。
 *
 * <p>与章节任务不同，本任务没有 run 关联：租约与账本仍走 creation_task /
 * book_creation_model_call，失败按整书模型失败语义退避或落规划 FAILED。
 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookVolumeWorker {
    /** KIND */
    private static final CreationTaskKind KIND = CreationTaskKind.BOOK_VOLUME_PLANNING;

    /** 执行 */
    private final BookCreationExecution executions;
    /** 计划 */
    private final BookPlanService plans;
    /** 智能体 */
    private final BookVolumePlannerAgent agent;
    /** 书籍 */
    private final BookInfoMapper books;
    /** 心跳 */
    private final BookLeaseHeartbeat heartbeats;
    /** 模型调用 */
    private final BookModelCalls modelCalls;
    /** 用户模型引用解析（setter 注入；缺位保持平台路径） */
    private BookModelRefResolver modelRefs;

    public BookVolumeWorker(BookCreationExecution executions, BookPlanService plans, BookVolumePlannerAgent agent,
                            BookInfoMapper books, BookLeaseHeartbeat heartbeats, BookModelCalls modelCalls) {
        this.executions = executions;
        this.plans = plans;
        this.agent = agent;
        this.books = books;
        this.heartbeats = heartbeats;
        this.modelCalls = modelCalls;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModelRefs(BookModelRefResolver modelRefs) {
        this.modelRefs = modelRefs;
    }

    /** 处理 */
    public void process(long taskId) {
        if (taskId <= 0) {
            return;
        }
        var claim = executions.claim(taskId, KIND);
        if (claim == null) {
            return;
        }
        String volumeKey;
        try {
            volumeKey = JsonUtil.fromJson(claim.params(), VolumePlanningContext.class).volumeKey();
        } catch (RuntimeException e) {
            plans.failVolumeRefinement(claim, "卷细化任务参数无效");
            return;
        }
        try (var watch = heartbeats.start(() -> executions.renew(claim, KIND))) {
            VolumePlanContent result;
            try {
                var plan = plans.get(claim.bookId(), claim.planId());
                var volume = plan.content() == null ? null : plan.content().volumes().stream()
                        .filter(item -> volumeKey.equals(item.volumeKey() == null ? null : item.volumeKey().toString()))
                        .findFirst().orElse(null);
                if (volume == null) {
                    throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "分卷不存在");
                }
                var book = books.selectById(claim.bookId());
                var modelRef = modelRefs == null ? null
                        : modelRefs.resolveForBook(claim.bookId(), CreationMode.STANDARD);
                result = modelCalls.execute(claim, "BOOK_VOLUME_PLANNING", () -> agent.generate(book, plan, volume, modelRef));
            } catch (BookModelFailure failure) {
                watch.check();
                if (failure.scheduledAt() != null) {
                    executions.defer(claim, KIND, failure);
                } else {
                    plans.failVolumeRefinement(claim, failure.getMessage());
                }
                return;
            } catch (BusinessException e) {
                watch.check();
                plans.failVolumeRefinement(claim, e.getMessage());
                return;
            }
            watch.check();
            plans.finishVolumeRefinement(claim, volumeKey, result);
        } catch (BookLeaseLost ignored) {
            // 租约失效：恢复扫描按 PENDING/RUNNING 过期重发，规划修订保持 GENERATING 可重试。
        }
    }
}
