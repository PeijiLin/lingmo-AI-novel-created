package com.linpj.novel.create.module.creation.pojo;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 整书任务活动聚合（P0/P1）：当前在做什么 + 进度 + 过程事件。
 *
 * <p>只读视图，数据全部来自现有账本（创建任务、阶段产物、模型调用、工具回执、
 * 导演决策、上下文快照、章节结算），不新增业务表。
 */
public record BookRunActivityVo(Current current, Progress progress, List<Event> events) {

    /** 当前记录类 */
    public record Current(String runStatus, String waitingReason, Integer chapterOrdinal, String chapterKey,
                          String stage, Integer round, String node, Instant startedAt,
                          ActiveModelCall activeModelCall) {
    }

    /** 有效模型调用记录类 */
    public record ActiveModelCall(String node, Long reservedTokens, Instant startedAt) {
    }

    /** 进度记录类 */
    public record Progress(int adopted, int ready, int running, int pending, int total) {
    }

    /**
     * 过程事件。kind 取值：STAGE / TOOL / DECISION / SETTLEMENT / CANON。
     * data 为各类型自己的字段（stage/round/tokens、tool/ok、action/reason、core/rag/wiki、pages/evidenceCount）。
     */
    public record Event(String id, Instant at, String kind, Integer chapterOrdinal, String chapterKey,
                        String label, String detail, Map<String, Object> data) {
    }
}
