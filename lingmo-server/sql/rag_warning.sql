-- 书级 RAG 警告：Embedding 鉴权失败（401/403）等确定性故障的显式提示（工作台横幅数据源）。
-- Apply after whole_book_creation.sql（book_creation_book_state 建表之后）。全部幂等，可重复执行。
BEGIN;

ALTER TABLE book_creation_book_state
    ADD COLUMN IF NOT EXISTS rag_warning_code TEXT,
    ADD COLUMN IF NOT EXISTS rag_warning_message TEXT,
    ADD COLUMN IF NOT EXISTS rag_warning_at TIMESTAMPTZ;

COMMIT;
