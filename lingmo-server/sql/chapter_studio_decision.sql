-- Chapter Studio Phase 1: per-chapter decision records for continuity findings.
-- One row per (run, chapter, issue); plans: A = rewrite/remove conflict, B = add buffer, C = unreliable narration.
-- Apply after chapter_studio_working_copy.sql. Idempotent.
BEGIN;

CREATE TABLE IF NOT EXISTS book_chapter_studio_decision (
    id              BIGSERIAL PRIMARY KEY,
    run_id          BIGINT    NOT NULL REFERENCES book_creation_run(id),
    chapter_key     UUID      NOT NULL,
    issue_id        TEXT      NOT NULL,
    plan            TEXT      NOT NULL CHECK (plan IN ('A', 'B', 'C')),
    note            TEXT,
    content_applied BOOLEAN   NOT NULL DEFAULT FALSE,
    created_by      BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (run_id, chapter_key, issue_id)
);

CREATE INDEX IF NOT EXISTS ix_chapter_studio_decision_run
    ON book_chapter_studio_decision (run_id, chapter_key);

COMMIT;
