-- 阶段 B / L3 依赖与影响分析。Apply after book_volumes.sql.
BEGIN;

-- 依赖账本：某章候选依赖的前序候选、证据来源与规划版本；用于影响传播与证据回溯。
CREATE TABLE IF NOT EXISTS book_creation_dependency (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES book_creation_run(id),
    dependent_kind TEXT NOT NULL,
    dependent_ordinal INTEGER NOT NULL CHECK (dependent_ordinal > 0),
    source_kind TEXT NOT NULL,
    source_id TEXT NOT NULL,
    source_ordinal INTEGER,
    detail JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (run_id, dependent_kind, dependent_ordinal, source_kind, source_id)
);

CREATE INDEX IF NOT EXISTS ix_book_dependency_dependent
    ON book_creation_dependency (run_id, dependent_ordinal);
CREATE INDEX IF NOT EXISTS ix_book_dependency_source
    ON book_creation_dependency (run_id, source_kind, source_id);

COMMIT;
