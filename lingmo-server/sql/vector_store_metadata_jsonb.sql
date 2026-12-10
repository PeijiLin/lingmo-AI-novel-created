-- vector_store.metadata: json -> jsonb + GIN 索引（Task 11 性能迁移）
--
-- 背景（AGENTS.md Perf note）：Spring AI 托管的 vector_store.metadata 列类型为 json，
-- 带 metadata 过滤的 kNN 查询无法命中表达式/GIN 索引，走 Seq Scan
-- （实测约 300ms @ 1 万行，端到端约 600ms）。规模接近 ~30k chunks 前应完成本迁移。
--
-- 前置：vector_store 表已存在（Spring AI PgVectorStore initializeSchema 建表后执行）；
--       本脚本只改列类型与加索引，不改 Spring AI 托管的列结构（AGENTS.md 约定例外流程）；
--       执行前请备份 vector_store（如 pg_dump 单表）或确保可由 novel_rag_chunk 重建投影。
-- 幂等：列已是 jsonb 时跳过类型变更；索引 IF NOT EXISTS。
-- 回滚：见文末注释（改回 json 并删索引；回滚后过滤查询退化为 Seq Scan，功能不受影响）。

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'vector_store'
          AND column_name = 'metadata'
          AND data_type = 'json'
    ) THEN
        EXECUTE 'ALTER TABLE public.vector_store ALTER COLUMN metadata TYPE jsonb USING metadata::jsonb';
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_vector_store_metadata_gin
    ON public.vector_store USING gin (metadata);

-- 回滚（手工执行，默认注释）：
-- DROP INDEX IF EXISTS public.idx_vector_store_metadata_gin;
-- ALTER TABLE public.vector_store ALTER COLUMN metadata TYPE json USING metadata::json;
