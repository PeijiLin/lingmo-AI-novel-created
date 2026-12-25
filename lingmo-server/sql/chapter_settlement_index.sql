-- =====================================================================
-- 结算热路径索引（whole_book_creation.sql 后置迁移，幂等，可重复执行）
--
-- 背景：chapter_settlement 此前只有 PK / UNIQUE(chapter_id, content_revision) /
-- UNIQUE(candidate_id)，而级联唤醒(pendingSuccessors)、接续门禁
-- (maxSettlementOrdinal / hasUnsettledPrefix)、到期扫描 due() 的前序阻挡子查询
-- 均以 book_id + ordinal 为谓词，全部走顺序扫表；数据量随 书数×章数×采用版本
-- 增长，是新加级联唤醒（每结算一章触发一次）与 10s 补偿扫描的热路径。
--
-- 部署：psql -v ON_ERROR_STOP=1 -f chapter_settlement_index.sql（任意时机可加，无数据回填）
-- =====================================================================

-- 主索引：覆盖同书按章序定位的全部路径
CREATE INDEX IF NOT EXISTS ix_chapter_settlement_book_ordinal
    ON chapter_settlement (book_id, ordinal);

-- 部分索引：due() 的前序阻挡子查询（core_status NOT IN ('DONE','SUPERSEDED')）
-- 与 PENDING 分支的选择性过滤
CREATE INDEX IF NOT EXISTS ix_chapter_settlement_unsettled
    ON chapter_settlement (book_id, ordinal)
    WHERE core_status IN ('PENDING', 'FAILED');
