-- Chapter Studio Phase 0: editable working copy per (run, chapter).
-- AI candidates remain immutable in book_creation_run_chapter_candidate;
-- author edits are stored here with an optimistic lock on working_revision.
-- Apply after whole_book_creation.sql. Idempotent.
BEGIN;

CREATE TABLE IF NOT EXISTS book_chapter_working_copy (
    id                BIGSERIAL PRIMARY KEY,
    run_id            BIGINT    NOT NULL REFERENCES book_creation_run(id),
    chapter_key       UUID      NOT NULL,
    base_candidate_id BIGINT,
    working_revision  BIGINT    NOT NULL DEFAULT 1,
    content           TEXT      NOT NULL,
    word_count        INTEGER   NOT NULL DEFAULT 0,
    review_status     TEXT      NOT NULL DEFAULT 'STALE'
        CHECK (review_status IN ('FRESH', 'STALE', 'RUNNING')),
    reviewed_revision BIGINT,
    updated_by        BIGINT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (run_id, chapter_key)
);

CREATE INDEX IF NOT EXISTS ix_chapter_working_copy_run
    ON book_chapter_working_copy (run_id);

COMMIT;
