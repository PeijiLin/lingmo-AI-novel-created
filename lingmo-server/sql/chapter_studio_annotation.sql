-- Chapter Studio Phase 2: author annotations anchored to a paragraph of the working text.
-- quote keeps the selected snippet for locating; note is the author's own remark.
-- Apply after chapter_studio_working_copy.sql. Idempotent.
BEGIN;

CREATE TABLE IF NOT EXISTS book_chapter_studio_annotation (
    id          BIGSERIAL PRIMARY KEY,
    run_id      BIGINT    NOT NULL REFERENCES book_creation_run(id),
    chapter_key UUID      NOT NULL,
    paragraph   INTEGER   NOT NULL DEFAULT 0,
    quote       TEXT,
    note        TEXT      NOT NULL,
    created_by  BIGINT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS ix_chapter_studio_annotation_run
    ON book_chapter_studio_annotation (run_id, chapter_key);

COMMIT;
