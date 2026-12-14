-- T6 找回密码申请单（降级版，无邮件通道）：匿名提交、运维线下处理。
-- 幂等新增表。处理手册：
--   1) 查看待处理：SELECT * FROM password_reset_request WHERE status='PENDING' ORDER BY create_time;
--   2) 生成临时密码哈希（BCrypt cost=12，pgcrypto 与服务端 favre BCrypt 互通）：
--        SELECT crypt('<临时密码>', gen_salt('bf', 12));
--      无 pgcrypto 时用 jshell 加载本地仓库的 bcrypt jar 生成（at.favre.lib:bcrypt）。
--   3) 重置并结案（替换占位符，临时密码经申请单里的 contact 带外告知用户）：
--        UPDATE user_info SET password = crypt('<临时密码>', gen_salt('bf', 12))
--         WHERE username = '<账号>';
--        UPDATE password_reset_request
--           SET status='PROCESSED', processed_at = NOW()
--         WHERE request_no = '<申请编号>';
--   4) 撤销该用户旧会话：真实键为集合 user:refresh_tokens:<userId>（成员是各 refresh token 本身），
--      逐个删除 refresh_token:<成员> 后再删集合本身，迫使用户以临时密码重新登录，
--      并在登录后立即用「修改密码」改正式密码。注意已签发的 access token 无吊销名单，
--      至多存活其剩余有效期（默认 30 分钟），接受该窗口或同步改小 expire-millis。
--   驳回：UPDATE password_reset_request SET status='REJECTED', processed_at=NOW() WHERE request_no='<编号>';

CREATE TABLE IF NOT EXISTS password_reset_request (
    id           BIGSERIAL PRIMARY KEY,
    request_no   VARCHAR(32)  NOT NULL,
    username     VARCHAR(128) NOT NULL,
    contact      VARCHAR(255),
    status       VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    create_time  TIMESTAMP    NOT NULL DEFAULT NOW(),
    processed_at TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_password_reset_request_no
    ON password_reset_request (request_no);

CREATE INDEX IF NOT EXISTS ix_password_reset_request_username_status
    ON password_reset_request (username, status);

-- 终审 Minor：每账号同时至多一张待处理单（并发提交由唯一索引收敛，服务层捕获后返既有编号）
CREATE UNIQUE INDEX IF NOT EXISTS ux_password_reset_request_pending
    ON password_reset_request (username) WHERE status = 'PENDING';
