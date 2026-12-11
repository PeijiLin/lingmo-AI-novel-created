-- C2 评论+评分：书籍评论表（整书评论可带 1-5 星评分，章节评论不带评分）。
-- 幂等：可重复执行。执行：psql -v ON_ERROR_STOP=1 -f book_comment.sql
-- 部署前置：先于包含评论接口的新 jar 执行，否则评论相关查询报表不存在。

CREATE TABLE IF NOT EXISTS book_comment (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL,
    book_id     BIGINT      NOT NULL,
    chapter_id  BIGINT,
    content     VARCHAR(1000) NOT NULL,
    score       SMALLINT,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_book_comment_score CHECK (score IS NULL OR (score >= 1 AND score <= 5))
);

-- 列表：按书+章、时间倒序
CREATE INDEX IF NOT EXISTS idx_book_comment_book_time
    ON book_comment (book_id, chapter_id, create_time DESC);

-- 每位用户每本书至多一份评分（整书评分为准；重复提交由服务层改为更新原行）
CREATE UNIQUE INDEX IF NOT EXISTS uk_book_comment_user_book_score
    ON book_comment (user_id, book_id)
    WHERE chapter_id IS NULL AND score IS NOT NULL;
