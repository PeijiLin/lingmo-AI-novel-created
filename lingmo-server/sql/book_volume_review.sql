-- L5 卷末审查：版本化范围审查报告。Apply after book_dependencies.sql.
BEGIN;

CREATE TABLE IF NOT EXISTS book_creation_volume_review (
    id BIGSERIAL PRIMARY KEY,
    book_id BIGINT NOT NULL REFERENCES book_info(id),
    run_id BIGINT NOT NULL REFERENCES book_creation_run(id),
    plan_id BIGINT NOT NULL,
    volume_key UUID,
    start_ordinal INTEGER NOT NULL CHECK (start_ordinal > 0),
    end_ordinal INTEGER NOT NULL CHECK (end_ordinal >= start_ordinal),
    scope_complete BOOLEAN NOT NULL DEFAULT false,
    initiator TEXT NOT NULL CHECK (initiator IN ('DIRECTOR', 'AUTHOR')),
    action_id TEXT,
    execution_task_id BIGINT REFERENCES creation_task(id),
    status TEXT NOT NULL DEFAULT 'GENERATING' CHECK (status IN ('GENERATING', 'DONE', 'FAILED')),
    version INTEGER NOT NULL CHECK (version > 0),
    input_fingerprint TEXT NOT NULL,
    input_digest JSONB NOT NULL,
    report JSONB,
    failure_code TEXT,
    failure_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (run_id, start_ordinal, end_ordinal, version)
);

-- 同一任务至多一条在途审查；DB 层兜底防重复发起（服务层另有检查）
CREATE UNIQUE INDEX IF NOT EXISTS ux_volume_review_generating
    ON book_creation_volume_review (run_id) WHERE status = 'GENERATING';

CREATE INDEX IF NOT EXISTS ix_volume_review_run
    ON book_creation_volume_review (run_id, id DESC);

COMMIT;
