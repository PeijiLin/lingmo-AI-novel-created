-- 用户自配大模型（按创作档位一行）。
-- 应在 code 部署前执行；幂等，可重复运行。整表为新增，不影响存量数据。
-- 整书链路在 Worker 执行时按书籍作者+档位解析配置（见 BookModelRefResolver），无需快照列。

CREATE TABLE IF NOT EXISTS user_model_config (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT       NOT NULL,
    tier              VARCHAR(16)  NOT NULL,
    base_url          VARCHAR(512) NOT NULL,
    api_key_encrypted TEXT         NOT NULL,
    api_key_masked    VARCHAR(16)  NOT NULL,
    model             VARCHAR(128) NOT NULL,
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    version           INT          NOT NULL DEFAULT 1,
    created_at        TIMESTAMP    NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMP    NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_user_model_config_user_tier
    ON user_model_config (user_id, tier);
