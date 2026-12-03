-- Run after chapter_content_revision.sql. Existing publication provenance stays NULL.
-- Run with psql -v ON_ERROR_STOP=1. Resolve any reported rows before re-running.
BEGIN;

LOCK TABLE create_book, book_chapter, book_content IN SHARE ROW EXCLUSIVE MODE;

DO $$
DECLARE
    conflicts jsonb;
BEGIN
    SELECT jsonb_agg(to_jsonb(problem)) INTO conflicts
    FROM (
        SELECT 'create_book' AS source, jsonb_build_array(book_id, number) AS key,
               array_agg(id ORDER BY id) AS row_ids
        FROM create_book
        WHERE book_id IS NOT NULL AND number IS NOT NULL
        GROUP BY book_id, number HAVING count(*) > 1
        UNION ALL
        SELECT 'book_chapter', jsonb_build_array(book_id, chapter_num), array_agg(id ORDER BY id)
        FROM book_chapter
        WHERE book_id IS NOT NULL AND chapter_num IS NOT NULL
        GROUP BY book_id, chapter_num HAVING count(*) > 1
        UNION ALL
        SELECT 'book_content', jsonb_build_array(chapter_id), array_agg(id ORDER BY id)
        FROM book_content
        WHERE chapter_id IS NOT NULL
        GROUP BY chapter_id HAVING count(*) > 1
        LIMIT 20
    ) problem;
    IF conflicts IS NOT NULL THEN
        RAISE EXCEPTION 'Duplicate chapter identities (up to 20): %', conflicts
            USING HINT = 'Review the listed rows before applying this migration.';
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_create_book_book_number ON create_book (book_id, number);
CREATE UNIQUE INDEX IF NOT EXISTS ux_book_chapter_book_number ON book_chapter (book_id, chapter_num);
CREATE UNIQUE INDEX IF NOT EXISTS ux_book_content_chapter ON book_content (chapter_id);

ALTER TABLE book_chapter
    ADD COLUMN IF NOT EXISTS source_draft_id BIGINT,
    ADD COLUMN IF NOT EXISTS source_content_revision BIGINT;

COMMIT;
