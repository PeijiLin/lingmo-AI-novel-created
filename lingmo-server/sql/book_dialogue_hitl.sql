-- HITL 对话与决策卡：问询卡结构化选项 + 规划提案裁定备注 + 对话时间线消息。
-- Apply after book_author_requests.sql. 全部幂等，可重复执行。
BEGIN;

-- 1) 问询卡：结构化选项 + 对话开场白 + 已选选项
ALTER TABLE book_creation_author_request
    ADD COLUMN IF NOT EXISTS intro TEXT,
    ADD COLUMN IF NOT EXISTS options JSONB,
    ADD COLUMN IF NOT EXISTS allow_other BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS reply_option_id TEXT;

-- 2) 规划提案：作者裁定备注
ALTER TABLE book_creation_plan_proposal
    ADD COLUMN IF NOT EXISTS resolution_note TEXT;

-- 3) 对话消息：只存自由文字；卡片与回执由两张卡表聚合
CREATE TABLE IF NOT EXISTS book_creation_dialogue_message (
    id                BIGSERIAL PRIMARY KEY,
    message_id        UUID NOT NULL,
    run_id            BIGINT NOT NULL REFERENCES book_creation_run(id),
    sender            TEXT NOT NULL CHECK (sender IN ('AUTHOR', 'DIRECTOR', 'SYSTEM')),
    content           TEXT NOT NULL,
    client_message_id UUID,
    author_id         BIGINT,
    delivered_at      TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (message_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_dialogue_message_client
    ON book_creation_dialogue_message (run_id, client_message_id)
    WHERE client_message_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_dialogue_message_run
    ON book_creation_dialogue_message (run_id, id);

COMMIT;
