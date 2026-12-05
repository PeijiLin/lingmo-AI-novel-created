-- Apply after chapter_publication_identity.sql and creation_task_result.sql.
BEGIN;

CREATE TABLE IF NOT EXISTS book_creation_plan (
    id BIGSERIAL PRIMARY KEY,
    book_id BIGINT NOT NULL REFERENCES book_info(id),
    revision INTEGER NOT NULL CHECK (revision > 0),
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    source_plan_id BIGINT REFERENCES book_creation_plan(id),
    status TEXT NOT NULL,
    intent JSONB NOT NULL,
    story_plan JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (book_id, revision),
    UNIQUE (id, book_id)
);

CREATE TABLE IF NOT EXISTS book_creation_plan_chapter (
    plan_id BIGINT NOT NULL REFERENCES book_creation_plan(id),
    chapter_key UUID NOT NULL,
    ordinal INTEGER NOT NULL CHECK (ordinal > 0),
    target_words INTEGER NOT NULL CHECK (target_words > 0),
    bound_draft_id BIGINT REFERENCES create_book(id),
    bound_content_revision BIGINT CHECK (bound_content_revision > 0),
    card JSONB NOT NULL,
    PRIMARY KEY (plan_id, chapter_key),
    UNIQUE (plan_id, ordinal),
    UNIQUE (plan_id, bound_draft_id),
    CHECK ((bound_draft_id IS NULL) = (bound_content_revision IS NULL))
);

ALTER TABLE book_creation_plan
    ADD COLUMN IF NOT EXISTS failure TEXT,
    ADD COLUMN IF NOT EXISTS continuation JSONB;

CREATE TABLE IF NOT EXISTS book_creation_run (
    id BIGSERIAL PRIMARY KEY,
    book_id BIGINT NOT NULL,
    plan_id BIGINT NOT NULL,
    source_run_id BIGINT REFERENCES book_creation_run(id),
    execution_mode TEXT NOT NULL DEFAULT 'WORKFLOW' CHECK (execution_mode IN ('WORKFLOW', 'AUTONOMOUS')),
    quality_mode TEXT NOT NULL CHECK (quality_mode IN ('FAST', 'STANDARD', 'REFINED', 'PRECISE')),
    start_ordinal INTEGER NOT NULL CHECK (start_ordinal > 0),
    end_ordinal INTEGER NOT NULL CHECK (end_ordinal >= start_ordinal),
    baseline JSONB NOT NULL,
    permissions JSONB NOT NULL DEFAULT '{}',
    budget JSONB NOT NULL DEFAULT '{}',
    status TEXT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    close_reason TEXT,
    idempotency_key TEXT NOT NULL,
    command_fingerprint TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (plan_id, book_id) REFERENCES book_creation_plan(id, book_id),
    UNIQUE (book_id, idempotency_key),
    UNIQUE (id, plan_id)
);

ALTER TABLE book_creation_run ADD COLUMN IF NOT EXISTS execution_mode TEXT;

UPDATE book_creation_run SET execution_mode = 'WORKFLOW' WHERE execution_mode IS NULL;

ALTER TABLE book_creation_run
    ALTER COLUMN execution_mode SET DEFAULT 'WORKFLOW',
    ALTER COLUMN execution_mode SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'book_creation_run'::regclass AND conname = 'book_creation_run_execution_mode_check'
    ) THEN
        ALTER TABLE book_creation_run ADD CONSTRAINT book_creation_run_execution_mode_check
            CHECK (execution_mode IN ('WORKFLOW', 'AUTONOMOUS'));
    END IF;
END $$;

ALTER TABLE book_creation_run VALIDATE CONSTRAINT book_creation_run_execution_mode_check;

ALTER TABLE book_creation_run
    ADD COLUMN IF NOT EXISTS trial_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS trial_confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS waiting_reason TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS ux_book_creation_one_active_run ON book_creation_run(book_id)
    WHERE status IN ('QUEUED', 'RUNNING', 'WAITING_CONFIRMATION', 'PAUSING', 'PAUSED', 'NEEDS_ATTENTION');

CREATE TABLE IF NOT EXISTS book_creation_run_command (
    run_id BIGINT NOT NULL REFERENCES book_creation_run(id),
    expected_version BIGINT NOT NULL CHECK (expected_version > 0),
    command_fingerprint TEXT NOT NULL,
    PRIMARY KEY (run_id, expected_version)
);

ALTER TABLE book_creation_run_command ADD COLUMN IF NOT EXISTS adoption_result JSONB;

ALTER TABLE creation_task
    ADD COLUMN IF NOT EXISTS book_run_id BIGINT REFERENCES book_creation_run(id),
    ADD COLUMN IF NOT EXISTS book_plan_id BIGINT REFERENCES book_creation_plan(id),
    ADD COLUMN IF NOT EXISTS book_execution_key TEXT,
    ADD COLUMN IF NOT EXISTS task_kind TEXT NOT NULL DEFAULT 'LEGACY_CHAPTER'
        CHECK (task_kind IN ('LEGACY_CHAPTER', 'BOOK_PLANNING', 'BOOK_DIRECTOR',
                              'BOOK_CHAPTER', 'BOOK_REVIEW', 'BOOK_EXTRACTION')),
    ADD COLUMN IF NOT EXISTS execution_generation BIGINT CHECK (execution_generation > 0),
    ADD COLUMN IF NOT EXISTS lease_until TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS heartbeat_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS ix_creation_task_book_run ON creation_task (book_run_id)
    WHERE book_run_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS ux_creation_task_book_execution_key ON creation_task (book_execution_key);
CREATE INDEX IF NOT EXISTS ix_creation_task_book_recovery ON creation_task (task_kind, status, lease_until, id)
    WHERE task_kind IN ('BOOK_PLANNING', 'BOOK_CHAPTER') AND status IN ('PENDING', 'RUNNING');

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'book_creation_plan'::regclass AND conname = 'fk_book_creation_plan_source_book'
    ) THEN
        ALTER TABLE book_creation_plan ADD CONSTRAINT fk_book_creation_plan_source_book
            FOREIGN KEY (source_plan_id, book_id) REFERENCES book_creation_plan(id, book_id);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'creation_task'::regclass AND conname = 'fk_creation_task_book_plan_owner'
    ) THEN
        ALTER TABLE creation_task
            ADD CONSTRAINT ck_creation_task_book_plan_requires_book CHECK (book_plan_id IS NULL OR book_id IS NOT NULL),
            ADD CONSTRAINT fk_creation_task_book_plan_owner
                FOREIGN KEY (book_plan_id, book_id) REFERENCES book_creation_plan(id, book_id);
    END IF;
END $$;

ALTER TABLE creation_stage_artifact
    ADD COLUMN IF NOT EXISTS input_fingerprint TEXT,
    ADD COLUMN IF NOT EXISTS execution_generation BIGINT CHECK (execution_generation > 0);

ALTER TABLE novel_node_checkpoint
    ADD COLUMN IF NOT EXISTS input_fingerprint TEXT,
    ADD COLUMN IF NOT EXISTS execution_generation BIGINT CHECK (execution_generation > 0),
    ADD COLUMN IF NOT EXISTS resume_input_hash TEXT;

CREATE TABLE IF NOT EXISTS book_creation_run_item (
    run_id BIGINT NOT NULL,
    plan_id BIGINT NOT NULL,
    chapter_key UUID NOT NULL,
    status TEXT NOT NULL,
    current_candidate_id BIGINT,
    execution_task_id BIGINT REFERENCES creation_task(id),
    attempt INTEGER NOT NULL DEFAULT 0 CHECK (attempt >= 0),
    retry_at TIMESTAMPTZ,
    PRIMARY KEY (run_id, chapter_key),
    FOREIGN KEY (run_id, plan_id) REFERENCES book_creation_run(id, plan_id),
    FOREIGN KEY (plan_id, chapter_key) REFERENCES book_creation_plan_chapter(plan_id, chapter_key)
);

CREATE TABLE IF NOT EXISTS book_creation_execution_card (
    run_id BIGINT NOT NULL,
    chapter_key UUID NOT NULL,
    revision INTEGER NOT NULL CHECK (revision > 0),
    card JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (run_id, chapter_key, revision),
    FOREIGN KEY (run_id, chapter_key) REFERENCES book_creation_run_item(run_id, chapter_key)
);

CREATE TABLE IF NOT EXISTS book_creation_context_snapshot (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL,
    chapter_key UUID NOT NULL,
    card_revision INTEGER NOT NULL,
    fingerprint TEXT NOT NULL,
    snapshot JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (run_id, chapter_key, card_revision)
        REFERENCES book_creation_execution_card(run_id, chapter_key, revision),
    UNIQUE (id, run_id, chapter_key),
    UNIQUE (run_id, chapter_key, fingerprint)
);

CREATE TABLE IF NOT EXISTS book_creation_candidate (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL,
    chapter_key UUID NOT NULL,
    revision INTEGER NOT NULL CHECK (revision > 0),
    task_id BIGINT NOT NULL UNIQUE REFERENCES creation_task(id),
    snapshot_id BIGINT NOT NULL,
    source_candidate_id BIGINT REFERENCES book_creation_candidate(id),
    content TEXT NOT NULL,
    review JSONB,
    continuity JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (snapshot_id, run_id, chapter_key)
        REFERENCES book_creation_context_snapshot(id, run_id, chapter_key),
    UNIQUE (run_id, chapter_key, revision),
    UNIQUE (id, run_id, chapter_key)
);

ALTER TABLE book_creation_candidate
    ADD COLUMN IF NOT EXISTS continuity_task_id BIGINT REFERENCES creation_task(id),
    ADD COLUMN IF NOT EXISTS continuity_report JSONB;
CREATE UNIQUE INDEX IF NOT EXISTS ux_book_creation_candidate_continuity_task
    ON book_creation_candidate(continuity_task_id) WHERE continuity_task_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_creation_task_book_extraction_recovery ON creation_task(status, lease_until, id)
    WHERE task_kind='BOOK_EXTRACTION' AND status IN ('PENDING', 'RUNNING');

ALTER TABLE book_creation_run
    ADD COLUMN IF NOT EXISTS superseded_by_run_id BIGINT REFERENCES book_creation_run(id);
ALTER TABLE book_creation_run_item
    ADD COLUMN IF NOT EXISTS rewrite_source_candidate_id BIGINT REFERENCES book_creation_candidate(id),
    ADD COLUMN IF NOT EXISTS rewrite_feedback TEXT;
ALTER TABLE creation_task ADD COLUMN IF NOT EXISTS book_manual_generation BIGINT;

-- Trials selected before continuity extraction was introduced must be checked before confirmation.
UPDATE book_creation_run r SET status='QUEUED', waiting_reason='CONTINUITY', version=version+1,
    updated_at=clock_timestamp()
WHERE r.status='WAITING_CONFIRMATION' AND r.waiting_reason='TRIAL'
  AND EXISTS (
      SELECT 1 FROM book_creation_run_item i
      JOIN book_creation_candidate ca ON ca.id=i.current_candidate_id AND ca.run_id=i.run_id
      WHERE i.run_id=r.id AND i.status='READY' AND ca.continuity->>'schemaVersion' IS DISTINCT FROM '1'
  );

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'book_creation_run_item'::regclass AND conname = 'fk_run_item_current_candidate'
    ) THEN
        ALTER TABLE book_creation_run_item ADD CONSTRAINT fk_run_item_current_candidate
            FOREIGN KEY (current_candidate_id, run_id, chapter_key)
            REFERENCES book_creation_candidate(id, run_id, chapter_key);
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS book_creation_book_state (
    book_id BIGINT PRIMARY KEY REFERENCES book_info(id),
    baseline_revision BIGINT NOT NULL DEFAULT 1 CHECK (baseline_revision > 0),
    settled_through_ordinal INTEGER NOT NULL DEFAULT 0 CHECK (settled_through_ordinal >= 0),
    rebuild_from_ordinal INTEGER CHECK (rebuild_from_ordinal > 0)
);

CREATE TABLE IF NOT EXISTS chapter_settlement (
    id BIGSERIAL PRIMARY KEY,
    chapter_id BIGINT NOT NULL REFERENCES create_book(id),
    content_revision BIGINT NOT NULL CHECK (content_revision > 0),
    book_id BIGINT NOT NULL REFERENCES book_info(id),
    ordinal INTEGER NOT NULL CHECK (ordinal > 0),
    candidate_id BIGINT UNIQUE REFERENCES book_creation_candidate(id),
    content_snapshot JSONB NOT NULL,
    extraction JSONB,
    core_status TEXT NOT NULL DEFAULT 'PENDING',
    rag_status TEXT NOT NULL DEFAULT 'PENDING',
    wiki_status TEXT NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (chapter_id, content_revision)
);

ALTER TABLE chapter_settlement ADD COLUMN IF NOT EXISTS adopted_by_user_id BIGINT;

CREATE TABLE IF NOT EXISTS book_creation_model_call (
    call_id UUID PRIMARY KEY,
    book_id BIGINT NOT NULL REFERENCES book_info(id),
    task_id BIGINT NOT NULL REFERENCES creation_task(id),
    reserved_tokens BIGINT NOT NULL CHECK (reserved_tokens >= 0),
    input_tokens BIGINT CHECK (input_tokens >= 0),
    output_tokens BIGINT CHECK (output_tokens >= 0),
    status TEXT NOT NULL CHECK (status IN ('RESERVED', 'USED', 'UNCERTAIN', 'RELEASED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS ix_book_creation_model_call_book ON book_creation_model_call (book_id, status);

ALTER TABLE creation_task
    ADD COLUMN IF NOT EXISTS book_retry_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS book_failure_code TEXT,
    ADD COLUMN IF NOT EXISTS book_pre_metering_tokens BIGINT;
UPDATE creation_task t SET book_pre_metering_tokens=t.total_tokens
WHERE t.task_kind='BOOK_CHAPTER' AND t.total_tokens > 0 AND t.book_pre_metering_tokens IS NULL
  AND NOT EXISTS (SELECT 1 FROM book_creation_model_call m WHERE m.task_id=t.id);

ALTER TABLE book_creation_model_call
    ADD COLUMN IF NOT EXISTS node_key TEXT,
    ADD COLUMN IF NOT EXISTS execution_generation BIGINT,
    ADD COLUMN IF NOT EXISTS total_tokens BIGINT CHECK (total_tokens >= 0),
    ADD COLUMN IF NOT EXISTS failure_code TEXT,
    ADD COLUMN IF NOT EXISTS retry_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS settled_at TIMESTAMPTZ;
CREATE INDEX IF NOT EXISTS ix_book_creation_model_call_node
    ON book_creation_model_call (task_id, node_key, created_at DESC);

CREATE TABLE IF NOT EXISTS creation_outbox (
    id BIGSERIAL PRIMARY KEY,
    business_key TEXT NOT NULL UNIQUE,
    event_type TEXT NOT NULL,
    partition_key TEXT NOT NULL,
    payload JSONB NOT NULL,
    delivery_attempt INTEGER NOT NULL DEFAULT 0 CHECK (delivery_attempt >= 0),
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS ix_creation_outbox_due ON creation_outbox (available_at, id)
    WHERE delivered_at IS NULL;

-- M11 正式结算：阶段失败原因与 RAG/Wiki 分阶段退避重试信息（每阶段以章节版本幂等）
ALTER TABLE chapter_settlement
    ADD COLUMN IF NOT EXISTS core_failure TEXT,
    ADD COLUMN IF NOT EXISTS rag_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS rag_retry_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS wiki_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS wiki_retry_at TIMESTAMPTZ;

-- A3.2 任务黑板：黑板版本（候选替换、状态结算、章卡细化、作者裁定等有效变化递增；心跳/轮询不递增）
ALTER TABLE book_creation_run ADD COLUMN IF NOT EXISTS blackboard_revision BIGINT NOT NULL DEFAULT 1;

COMMIT;
