package com.linpj.novel.create.module.creation.mapper;

import com.linpj.novel.create.module.creation.bookcreation.outbox.CreationOutboxEntry;
import org.apache.ibatis.annotations.Param;
import java.time.Instant;

public interface CreationOutboxMapper {
    int enqueue(@Param("businessKey") String businessKey, @Param("eventType") String eventType,
                @Param("partitionKey") String partitionKey, @Param("payload") String payload,
                @Param("availableAt") Instant availableAt);

    boolean matches(@Param("businessKey") String businessKey, @Param("eventType") String eventType,
                    @Param("partitionKey") String partitionKey, @Param("payload") String payload);

    int reopen(@Param("key") String key);

    // 缩短数据库事务：只租用消息，提交后由 relay 等待 broker 确认。
    CreationOutboxEntry claimNext();

    int markDelivered(@Param("id") long id, @Param("attempt") int attempt);

    int reschedule(@Param("id") long id, @Param("attempt") int attempt,
                   @Param("delaySeconds") int delaySeconds);
}
