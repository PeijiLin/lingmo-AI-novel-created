-- T9 排行分榜：按日阅读统计。应在部署日/周榜代码前执行；幂等新增表，不影响存量。
-- 历史阅读量无按日明细：日/周榜自上线时刻起累计，总榜继续使用 book_info.visit_count。

CREATE TABLE IF NOT EXISTS book_visit_daily (
    id          BIGSERIAL PRIMARY KEY,
    book_id     BIGINT      NOT NULL,
    stat_date   DATE        NOT NULL,
    visit_count INT         NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_book_visit_daily_book_date
    ON book_visit_daily (book_id, stat_date);
