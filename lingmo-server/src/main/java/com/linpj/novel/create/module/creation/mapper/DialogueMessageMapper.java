package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/** HITL 对话时间线的自由文字消息；决策卡与回执仍由两张卡表聚合。 */
@Mapper
public interface DialogueMessageMapper {

    record NewMessage(long runId, String messageId, String sender, String content,
                      String clientMessageId, Long authorId, boolean delivered) {}

    record Row(long id, String messageId, long runId, String sender, String content, String clientMessageId,
               Long authorId, Instant deliveredAt, Instant createdAt) {
        @AutomapConstructor
        public Row {}
    }

    /** 插入 */
    Long insert(@Param("message") NewMessage message);

    /** 按客户端消息ID查找 */
    Row findByClientMessageId(@Param("runId") long runId, @Param("clientMessageId") String clientMessageId);

    /** 按消息ID查找 */
    Row findByMessageId(@Param("messageId") String messageId);

    /** 最近 limit 条（倒序），服务层反转为时间线升序。 */
    List<Row> listByRun(@Param("runId") long runId, @Param("limit") int limit);

    /** 该任务尚未并入任何答复的作者消息，按 id 升序。 */
    List<Row> findUndeliveredByRun(@Param("runId") long runId);

    /** 按运行标记Delivered */
    int markDeliveredByRun(@Param("runId") long runId);
}
