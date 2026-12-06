-- 阶段 B / L1 分卷规划。Apply after book_author_requests.sql.
BEGIN;

-- 卷是规划的从属结构：稳定卷键 + 连续章序区间 + 本卷概要/承接条件。
CREATE TABLE IF NOT EXISTS book_creation_plan_volume (
    id BIGSERIAL PRIMARY KEY,
    plan_id BIGINT NOT NULL REFERENCES book_creation_plan(id),
    volume_key UUID NOT NULL,
    volume_no INTEGER NOT NULL CHECK (volume_no > 0),
    start_ordinal INTEGER NOT NULL CHECK (start_ordinal > 0),
    end_ordinal INTEGER NOT NULL CHECK (end_ordinal >= start_ordinal),
    target_words INTEGER CHECK (target_words > 0),
    goal TEXT,
    main_conflict TEXT,
    turn TEXT,
    end_change TEXT,
    next_condition TEXT,
    summary JSONB,
    status TEXT NOT NULL DEFAULT 'SUMMARY',
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (plan_id, volume_key),
    UNIQUE (plan_id, volume_no),
    UNIQUE (plan_id, start_ordinal)
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_plan_volume_end
    ON book_creation_plan_volume (plan_id, end_ordinal);

ALTER TABLE book_creation_plan_chapter ADD COLUMN IF NOT EXISTS volume_key UUID;

CREATE INDEX IF NOT EXISTS ix_plan_chapter_volume
    ON book_creation_plan_chapter (plan_id, volume_key) WHERE volume_key IS NOT NULL;

-- 卷细化是规划级异步任务：扩展任务类型约束与恢复索引。
ALTER TABLE creation_task DROP CONSTRAINT IF EXISTS creation_task_task_kind_check;
ALTER TABLE creation_task ADD CONSTRAINT creation_task_task_kind_check
    CHECK (task_kind IN ('LEGACY_CHAPTER', 'BOOK_PLANNING', 'BOOK_VOLUME_PLANNING', 'BOOK_DIRECTOR',
                         'BOOK_CHAPTER', 'BOOK_REVIEW', 'BOOK_EXTRACTION'));

DROP INDEX IF EXISTS ix_creation_task_book_recovery;
CREATE INDEX IF NOT EXISTS ix_creation_task_book_recovery
    ON creation_task (task_kind, status, lease_until, id)
    WHERE task_kind IN ('BOOK_PLANNING', 'BOOK_VOLUME_PLANNING', 'BOOK_DIRECTOR', 'BOOK_CHAPTER')
      AND status IN ('PENDING', 'RUNNING');

COMMIT;
