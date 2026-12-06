-- A2 导演决策与调度。Apply after whole_book_creation.sql.
BEGIN;

-- 导演决策账本：一拍一行，回合号在任务内唯一（含 OBSOLETE/REJECTED，重投不重开回合）。
CREATE TABLE IF NOT EXISTS book_creation_director_decision (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES book_creation_run(id),
    round_no INTEGER NOT NULL CHECK (round_no > 0),
    execution_task_id BIGINT NOT NULL REFERENCES creation_task(id),
    action_id UUID NOT NULL,
    action TEXT NOT NULL,
    target_chapter_key UUID,
    target_range_start INTEGER,
    target_range_end INTEGER,
    candidate_revision INTEGER,
    reason TEXT NOT NULL,
    evidence_ids JSONB NOT NULL DEFAULT '[]',
    payload JSONB,
    input_fingerprint TEXT NOT NULL,
    expected_blackboard_revision BIGINT NOT NULL,
    status TEXT NOT NULL,
    child_task_id BIGINT REFERENCES creation_task(id),
    usage_input_tokens BIGINT,
    usage_output_tokens BIGINT,
    usage_total_tokens BIGINT,
    detail TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (run_id, round_no),
    UNIQUE (action_id),
    UNIQUE (execution_task_id),
    CHECK ((target_range_start IS NULL) = (target_range_end IS NULL)),
    CHECK (target_range_start IS NULL OR target_range_end >= target_range_start)
);

CREATE INDEX IF NOT EXISTS ix_director_decision_run
    ON book_creation_director_decision (run_id, round_no);
CREATE INDEX IF NOT EXISTS ix_director_decision_target
    ON book_creation_director_decision (run_id, target_chapter_key, round_no)
    WHERE target_chapter_key IS NOT NULL;

-- 恢复扫描纳入导演任务（原索引只覆盖规划与章节子任务）。
DROP INDEX IF EXISTS ix_creation_task_book_recovery;
CREATE INDEX IF NOT EXISTS ix_creation_task_book_recovery
    ON creation_task (task_kind, status, lease_until, id)
    WHERE task_kind IN ('BOOK_PLANNING', 'BOOK_DIRECTOR', 'BOOK_CHAPTER')
      AND status IN ('PENDING', 'RUNNING');

COMMIT;
