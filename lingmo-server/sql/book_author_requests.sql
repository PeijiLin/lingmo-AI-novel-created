-- A4 作者处理请求与规划变更提案。Apply after book_director.sql.
BEGIN;

-- 作者卡点账本：普通问询 / 重写授权；稳定请求 ID，答复与消费幂等持久化。
CREATE TABLE IF NOT EXISTS book_creation_author_request (
    id BIGSERIAL PRIMARY KEY,
    request_id UUID NOT NULL,
    run_id BIGINT NOT NULL REFERENCES book_creation_run(id),
    decision_id BIGINT REFERENCES book_creation_director_decision(id),
    origin_role TEXT NOT NULL,
    execution_task_id BIGINT REFERENCES creation_task(id),
    node_id TEXT,
    variant TEXT,
    attempt INTEGER,
    snapshot_id BIGINT,
    suspended_step_no INTEGER,
    candidate_id BIGINT,
    chapter_key UUID,
    request_type TEXT NOT NULL,
    question TEXT NOT NULL,
    input_fingerprint TEXT NOT NULL,
    status TEXT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    reply_type TEXT,
    reply_text TEXT,
    replied_by BIGINT,
    replied_at TIMESTAMPTZ,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (request_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_author_request_pending
    ON book_creation_author_request (run_id) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS ix_author_request_task
    ON book_creation_author_request (execution_task_id, node_id, suspended_step_no)
    WHERE execution_task_id IS NOT NULL;

-- 规划变更提案：与状态事实提案（novel_canon_proposal）分开管理。
CREATE TABLE IF NOT EXISTS book_creation_plan_proposal (
    id BIGSERIAL PRIMARY KEY,
    proposal_id UUID NOT NULL,
    run_id BIGINT NOT NULL REFERENCES book_creation_run(id),
    decision_id BIGINT REFERENCES book_creation_director_decision(id),
    base_plan_id BIGINT NOT NULL REFERENCES book_creation_plan(id),
    base_plan_version BIGINT NOT NULL,
    diff JSONB NOT NULL,
    reason TEXT NOT NULL,
    impact JSONB,
    status TEXT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    resolved_by BIGINT,
    resolved_at TIMESTAMPTZ,
    successor_plan_id BIGINT REFERENCES book_creation_plan(id),
    successor_run_id BIGINT REFERENCES book_creation_run(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (proposal_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_plan_proposal_pending
    ON book_creation_plan_proposal (run_id) WHERE status = 'PENDING';

COMMIT;
