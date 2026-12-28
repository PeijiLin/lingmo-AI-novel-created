package com.linpj.novel.create.module.creation.mapper;

import com.linpj.novel.create.module.creation.bookcreation.outbox.CreationOutboxEntry;
import org.apache.ibatis.annotations.Param;
import java.time.Instant;

/** 创建发件箱数据访问接口 */
public interface CreationOutboxMapper {
    /** 入队 */
    int enqueue(@Param("businessKey") String businessKey, @Param("eventType") String eventType,
                @Param("partitionKey") String partitionKey, @Param("payload") String payload,
                @Param("availableAt") Instant availableAt);

    /** 匹配 */
    boolean matches(@Param("businessKey") String businessKey, @Param("eventType") String eventType,
                    @Param("partitionKey") String partitionKey, @Param("payload") String payload);

    /** 重开 */
    int reopen(@Param("key") String key);

    // 缩短数据库事务：只租用消息，提交后由 relay 等待 broker 确认。
    CreationOutboxEntry claimNext();

    /** 标记Delivered */
    int markDelivered(@Param("id") long id, @Param("attempt") int attempt);

    /** reschedule */
    int reschedule(@Param("id") long id, @Param("attempt") int attempt,
                   @Param("delaySeconds") int delaySeconds);
}
