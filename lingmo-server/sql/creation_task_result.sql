-- Apply after multi_agent.sql, before deploying code that reads or writes final results.
CREATE TABLE IF NOT EXISTS creation_task_result (
    task_id BIGINT PRIMARY KEY REFERENCES creation_task(id) ON DELETE CASCADE,
    result_type TEXT NOT NULL,
    schema_version INTEGER NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
