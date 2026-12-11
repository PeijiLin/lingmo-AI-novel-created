-- C4 阅读进度/批注上云：每用户每本书一行进度（最新章节+滚动位置+读完标记），批注按客户端 uuid 幂等同步。
-- 幂等：可重复执行。执行：psql -v ON_ERROR_STOP=1 -f reading_progress.sql
-- 部署前置：先于包含同步接口的新 jar 执行。

CREATE TABLE IF NOT EXISTS user_read_progress (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT NOT NULL,
    book_id     BIGINT NOT NULL,
    chapter_id  BIGINT NOT NULL,
    scroll_y    BIGINT NOT NULL DEFAULT 0,
    finished_at TIMESTAMPTZ,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_user_read_progress_user_book UNIQUE (user_id, book_id)
);

CREATE TABLE IF NOT EXISTS user_annotation (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT NOT NULL,
    client_id   VARCHAR(64) NOT NULL,
    book_id     BIGINT NOT NULL,
    chapter_id  BIGINT NOT NULL,
    quote       TEXT NOT NULL,
    note        TEXT NOT NULL DEFAULT '',
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_user_annotation_user_client UNIQUE (user_id, client_id)
);

CREATE INDEX IF NOT EXISTS idx_user_annotation_user_book
    ON user_annotation (user_id, book_id, chapter_id);
