-- 设定集（Story Bible）：书级、可版本化、可编辑草稿。
-- 应用（apply）后落到 character_cards / character_relationships / novel_wiki_page / book_info.world_setting。
-- 幂等：可重复执行；revision 递增保留历史修订。
CREATE TABLE IF NOT EXISTS book_story_bible (
    id BIGSERIAL PRIMARY KEY,
    book_id BIGINT NOT NULL REFERENCES book_info(id),
    revision INTEGER NOT NULL CHECK (revision > 0),
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    status TEXT NOT NULL,              -- GENERATING / DRAFT / CONFIRMED / FAILED
    source TEXT NOT NULL,              -- AI / MANUAL / MIXED
    content JSONB NOT NULL,
    failure TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (book_id, revision),
    UNIQUE (id, book_id)
);

CREATE INDEX IF NOT EXISTS idx_story_bible_book ON book_story_bible(book_id, revision DESC);

-- 设定集任务是书级任务（book_plan_id 可空）：扩展任务类型约束（含 P0 的 BOOK_PLAN_EXTENSION）。
ALTER TABLE creation_task DROP CONSTRAINT IF EXISTS creation_task_task_kind_check;
ALTER TABLE creation_task ADD CONSTRAINT creation_task_task_kind_check
    CHECK (task_kind IN ('LEGACY_CHAPTER', 'BOOK_PLANNING', 'BOOK_PLAN_EXTENSION', 'BOOK_BIBLE',
                         'BOOK_VOLUME_PLANNING', 'BOOK_DIRECTOR', 'BOOK_CHAPTER', 'BOOK_REVIEW',
                         'BOOK_EXTRACTION'));
