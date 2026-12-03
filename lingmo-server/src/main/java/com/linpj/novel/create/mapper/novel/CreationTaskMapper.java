package com.linpj.novel.create.mapper.novel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.pojo.entity.CreationTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 创作任务 Mapper
 *
 * @author HL
 */
@Mapper
public interface CreationTaskMapper extends BaseMapper<CreationTask> {
    @Insert("""
            WITH completed AS (
                UPDATE creation_task
                SET status='COMPLETED', degraded=#{degraded}, total_tokens=#{tokens},
                    elapsed_ms=#{elapsedMs}, updated_at=CURRENT_TIMESTAMP
                WHERE id=#{taskId} AND status='RUNNING'
                RETURNING id
            )
            INSERT INTO creation_task_result(task_id, result_type, schema_version, payload)
            SELECT id, 'CHAPTER_DRAFT', 1, CAST(#{payload} AS jsonb) FROM completed
            """)
    int completeWithResult(@Param("taskId") Long taskId, @Param("degraded") boolean degraded,
                           @Param("tokens") int tokens, @Param("elapsedMs") long elapsedMs,
                           @Param("payload") String payload);

    @Select("""
            SELECT CAST(payload AS text) FROM creation_task_result
            WHERE task_id=#{taskId} AND result_type='CHAPTER_DRAFT' AND schema_version=1
            """)
    String selectChapterResult(@Param("taskId") Long taskId);
}
