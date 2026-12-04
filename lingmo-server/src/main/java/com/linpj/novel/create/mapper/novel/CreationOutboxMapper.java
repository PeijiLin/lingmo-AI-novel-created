package com.linpj.novel.create.mapper.novel;

import com.linpj.novel.create.bookcreation.CreationOutboxEntry;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.time.Instant;

public interface CreationOutboxMapper {
    @Insert("""
            INSERT INTO creation_outbox (business_key, event_type, partition_key, payload, available_at)
            VALUES (#{businessKey}, #{eventType}, #{partitionKey}, CAST(#{payload} AS jsonb),
                    COALESCE(#{availableAt,jdbcType=TIMESTAMP}, CURRENT_TIMESTAMP))
            ON CONFLICT (business_key) DO NOTHING
            """)
    int enqueue(@Param("businessKey") String businessKey, @Param("eventType") String eventType,
                @Param("partitionKey") String partitionKey, @Param("payload") String payload,
                @Param("availableAt") Instant availableAt);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM creation_outbox WHERE business_key = #{businessKey}
                AND event_type = #{eventType} AND partition_key = #{partitionKey}
                AND payload = CAST(#{payload} AS jsonb)
            )
            """)
    boolean matches(@Param("businessKey") String businessKey, @Param("eventType") String eventType,
                    @Param("partitionKey") String partitionKey, @Param("payload") String payload);

    @Update("""
            UPDATE creation_outbox SET delivered_at=NULL, available_at=clock_timestamp()
            WHERE business_key=#{key} AND delivered_at <= clock_timestamp() - INTERVAL '10 seconds'
            """)
    int reopen(@Param("key") String key);

    // 缩短数据库事务：只租用消息，提交后由 relay 等待 broker 确认。
    @Select(value = """
            WITH due AS (
                SELECT id FROM creation_outbox
                WHERE delivered_at IS NULL AND available_at <= CURRENT_TIMESTAMP
                ORDER BY available_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
            )
            UPDATE creation_outbox o
            SET delivery_attempt = o.delivery_attempt + 1,
                available_at = CURRENT_TIMESTAMP + INTERVAL '2 minutes'
            FROM due WHERE o.id = due.id
            RETURNING o.id, o.business_key, o.event_type, o.partition_key,
                      CAST(o.payload AS text) AS payload, o.delivery_attempt
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    CreationOutboxEntry claimNext();

    @Update("""
            UPDATE creation_outbox SET delivered_at = CURRENT_TIMESTAMP
            WHERE id = #{id} AND delivery_attempt = #{attempt} AND delivered_at IS NULL
            """)
    int markDelivered(@Param("id") long id, @Param("attempt") int attempt);

    @Update("""
            UPDATE creation_outbox
            SET available_at = CURRENT_TIMESTAMP + make_interval(secs => #{delaySeconds})
            WHERE id = #{id} AND delivery_attempt = #{attempt} AND delivered_at IS NULL
            """)
    int reschedule(@Param("id") long id, @Param("attempt") int attempt,
                   @Param("delaySeconds") int delaySeconds);
}
