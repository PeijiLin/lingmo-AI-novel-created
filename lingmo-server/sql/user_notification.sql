-- T7 站内通知：整书卡点/待处理事件汇入顶栏通知中心。幂等新增表。
-- link 为站内前端路由（如 /creation/123），由前端 router.push 跳转。

CREATE TABLE IF NOT EXISTS user_notification (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL,
    type        VARCHAR(32) NOT NULL,
    title       VARCHAR(128) NOT NULL,
    content     TEXT,
    link        VARCHAR(255),
    is_read     SMALLINT    NOT NULL DEFAULT 0,
    read_at     TIMESTAMP,
    version     INT         NOT NULL DEFAULT 0,
    create_time TIMESTAMP   NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS ix_user_notification_user_unread
    ON user_notification (user_id, is_read, create_time DESC);
