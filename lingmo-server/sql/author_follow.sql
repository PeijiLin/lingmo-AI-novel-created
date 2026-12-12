-- T11 作者关注：幂等新增表。关注/取关均只认登录态，重复操作靠唯一键 + 先查后写幂等。

CREATE TABLE IF NOT EXISTS author_follow (
    id               BIGSERIAL PRIMARY KEY,
    follower_user_id BIGINT    NOT NULL,
    author_id        BIGINT    NOT NULL,
    create_time      TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_author_follow_pair
    ON author_follow (follower_user_id, author_id);

CREATE INDEX IF NOT EXISTS ix_author_follow_author
    ON author_follow (author_id);
