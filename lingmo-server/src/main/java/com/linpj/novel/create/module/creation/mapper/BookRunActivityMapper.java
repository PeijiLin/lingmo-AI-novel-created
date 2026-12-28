package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/**
 * 整书任务活动读模型（只读聚合，不写库）。
 *
 * <p>工具回执的 run_id 是 creation_task.id，不是 book_creation_run.id；
 * 统一用 creation_task.book_run_id 关联回整书任务。
 */
@Mapper
public interface BookRunActivityMapper {

    record ProgressRow(int adopted, int ready, int running, int pending, int total) {
    }

    record CurrentRow(int ordinal, String chapterKey, String itemStatus, Long taskId, String taskStatus,
                      String stage, Integer round, Instant stageStartedAt) {
    }

    record ActiveCallRow(String node, Long reservedTokens, Instant startedAt) {
    }

    record StageRow(long id, String stage, int round, Long tokens, Long elapsedMs, Instant at,
                    Integer ordinal, String chapterKey) {
    }

    record ToolRow(long id, String tool, Boolean ok, Long costMs, String nodeId, Instant at,
                   Integer ordinal, String chapterKey) {
    }

    record DecisionRow(long id, String action, String reason, String status, Instant at,
                       Integer ordinal, String chapterKey, Integer rangeStart, Integer rangeEnd) {
    }

    record SettlementRow(long id, int ordinal, String core, String rag, String wiki, Instant at) {
    }

    record CanonRow(long id, String chapterKey, Integer ordinal, String wikiJson, Integer evidenceCount,
                    Instant at) {
    }

    /** 进度 */
    ProgressRow progress(@Param("runId") long runId);

    /** 当前 */
    CurrentRow current(@Param("runId") long runId);

    /** 有效模型调用 */
    ActiveCallRow activeModelCall(@Param("runId") long runId);

    /** 阶段事件 */
    List<StageRow> stageEvents(@Param("runId") long runId, @Param("limit") int limit);

    /** 工具事件 */
    List<ToolRow> toolEvents(@Param("runId") long runId, @Param("limit") int limit);

    /** 决策事件 */
    List<DecisionRow> decisionEvents(@Param("runId") long runId, @Param("limit") int limit);

    /** 结算事件 */
    List<SettlementRow> settlementEvents(@Param("bookId") long bookId, @Param("from") int from,
                                         @Param("to") int to, @Param("limit") int limit);

    /** 正典事件 */
    List<CanonRow> canonEvents(@Param("runId") long runId, @Param("limit") int limit);
}
