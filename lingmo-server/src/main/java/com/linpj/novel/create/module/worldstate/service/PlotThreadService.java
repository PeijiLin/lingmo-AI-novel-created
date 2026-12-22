package com.linpj.novel.create.module.worldstate.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.linpj.novel.create.module.worldstate.entity.NovelPlotThread;
import com.linpj.novel.create.module.creation.pipeline.model.PlotOperation;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 伏笔账本服务（核心资产）
 *
 * 准入规则（设计 5.3）：plot_threads 的 PLANT/RESOLVE 以 Planner 声明 + Critic 复核为准入
 * （写作意图先入账，防止"写了但没人记账"），正文内联 <!--plot:--> 标记只做补充。
 *
 * @author HL
 */
public interface PlotThreadService extends IService<NovelPlotThread> {

    /** 列出本书所有活跃（OPEN）伏笔 */
    List<NovelPlotThread> listActiveThreads(Long bookId);

    /**
     * 渲染活跃伏笔清单为 prompt 文本（创作侧口径：不含 whoKnows/secretKey，也不含回收排期——
     * 排期属 meta 信息，伏笔回收时点不下发 Writer，防止提前兑付；v2.0 4.4 可见性矩阵）
     */
    String renderActiveThreads(Long bookId);

    /**
     * 渲染活跃伏笔清单为 Planner/Critic 侧 prompt 文本（meta 口径：B1-3 伏笔排期 + 逾期提醒回灌）。
     * currentChapterId 参与逾期判定；null/章号解析失败时仅渲染无逾期标注。
     */
    String renderPlannerThreads(Long bookId, Long currentChapterId);

    /**
     * 带知情边界的秘密线程（v2.0 M2-C5，RC-05 数据源）：OPEN + whoKnows 非空。
     */
    List<NovelPlotThread> listSecretThreads(Long bookId);

    /** whoKnows JSONB 归一化为 Long 集合（Jackson 反序列化为 Number，统一 longValue；脏值跳过） */
    static Set<Long> whoKnowsOf(NovelPlotThread thread) {
        Set<Long> result = new HashSet<>();
        if (thread == null || thread.getWhoKnows() == null) {
            return result;
        }
        if (thread.getWhoKnows() instanceof java.util.Collection<?> collection) {
            collection.stream()
                    .filter(Objects::nonNull)
                    .forEach(item -> {
                        if (item instanceof Number number) {
                            result.add(number.longValue());
                        } else {
                            try {
                                result.add(Long.parseLong(String.valueOf(item)));
                            } catch (NumberFormatException ignored) {
                                // 脏值跳过：集合判定鲁棒性优先
                            }
                        }
                    });
        }
        return result;
    }

    /**
     * 应用 Planner 声明的伏笔操作（Critic 复核通过后调用）
     * PLANT：threadId 为空则按 description 新埋（幂等：同描述已存在则跳过）
     * RESOLVE：按 threadId 收束（状态置 RESOLVED + 记录收束章节）
     * ADVANCE：推进记账（更新时间戳，描述保持）
     */
    void applyPlotOperations(Long bookId, Long chapterId, List<PlotOperation> plotOps);

    /** 从正文提取内联伏笔标记 <!--plot: 描述--> */
    List<String> extractInlinePlotMarks(String text);

    /** 剥离正文中的内联伏笔标记，返回干净正文 */
    String stripInlinePlotMarks(String text);

    /** 内联标记入账（新增 OPEN 伏笔；幂等：同描述已存在则跳过） */
    void recordInlinePlotMarks(Long bookId, Long chapterId, List<String> descriptions);
}
