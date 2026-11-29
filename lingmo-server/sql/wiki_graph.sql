-- Wiki 图谱边表（在 wiki_rag.sql 之后执行）
-- 幂等：IF NOT EXISTS，可在已有库上重复执行。
CREATE TABLE IF NOT EXISTS novel_wiki_edge (
    id                BIGSERIAL PRIMARY KEY,
    book_id           BIGINT NOT NULL,
    from_page_id      BIGINT NOT NULL REFERENCES novel_wiki_page(id) ON DELETE CASCADE,
    to_page_id        BIGINT NOT NULL REFERENCES novel_wiki_page(id) ON DELETE CASCADE,
    relation_type     VARCHAR(40) NOT NULL,
    description       TEXT,
    source_chapter_id BIGINT,
    chapter_num       INTEGER,
    confidence        NUMERIC(3,2),
    status            VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_wiki_edge UNIQUE (book_id, from_page_id, to_page_id, relation_type),
    CONSTRAINT ck_wiki_edge_self CHECK (from_page_id <> to_page_id)
);

CREATE INDEX IF NOT EXISTS idx_wiki_edge_book ON novel_wiki_edge(book_id, relation_type);

-- 锚点幂等键：同一页、同一来源、同一字段只留一条（同一章微调后重跑 curator 不重复追加）
CREATE UNIQUE INDEX IF NOT EXISTS uk_wiki_anchor_src
    ON novel_wiki_anchor(page_id, source_type, source_id, field);
