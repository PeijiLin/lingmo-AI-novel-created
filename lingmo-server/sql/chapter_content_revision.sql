-- Apply after the base schema and before deploying the version-aware chapter editor.
ALTER TABLE create_book ADD COLUMN IF NOT EXISTS content_revision BIGINT NOT NULL DEFAULT 1;
