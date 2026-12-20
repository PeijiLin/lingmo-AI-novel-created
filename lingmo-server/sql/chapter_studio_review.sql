-- Chapter Studio Phase 1: persist re-review results on the working copy.
-- review_report holds the latest Critic report for the reviewed working revision;
-- reviewed_at records when it was produced. Apply after chapter_studio_working_copy.sql. Idempotent.
BEGIN;

ALTER TABLE book_chapter_working_copy ADD COLUMN IF NOT EXISTS review_report JSONB;
ALTER TABLE book_chapter_working_copy ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMPTZ;

COMMIT;
