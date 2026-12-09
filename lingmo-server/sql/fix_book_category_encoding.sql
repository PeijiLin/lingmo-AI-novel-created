-- 修复 work_direction 编码损坏（历史以 GBK 导入，中文被写成字面 '??'，实测发现 2026-12-09）
-- 影响：book_category/work_direction 默认值与种子、author_info/book_info.work_direction 默认值
-- 必须以 UTF-8 客户端编码执行：psql -v client_encoding=UTF8 -f 本文件
-- （或保证 psql 客户端编码为 UTF8，否则中文再次损坏）

-- 1) 三张表 work_direction 默认值恢复为「男频」（与 migrate_work_direction_varchar.sql 意图一致）
ALTER TABLE book_category ALTER COLUMN work_direction SET DEFAULT '男频';
ALTER TABLE author_info   ALTER COLUMN work_direction SET DEFAULT '男频';
ALTER TABLE book_info     ALTER COLUMN work_direction SET DEFAULT '男频';

-- 2) 已落库的损坏行修复为默认值语义
UPDATE book_info   SET work_direction = '男频' WHERE work_direction = '??';
UPDATE author_info SET work_direction = '男频' WHERE work_direction = '??';

-- 3) 分类种子重灌（base_schema.sql 意图：男频 5 + 女频 4）；先清损坏种子行
DELETE FROM book_category WHERE work_direction = '??';

-- 注意：分类列表走 Redis 缓存（Cache:Novel:categories，DB15，无过期），数据变更后须删除该键：
--   redis-cli -n 15 DEL "Cache:Novel:categories"

INSERT INTO book_category (work_direction, name, sort) VALUES
    ('男频', '玄幻', 1), ('男频', '都市', 2), ('男频', '仙侠', 3), ('男频', '科幻', 4), ('男频', '历史', 5),
    ('女频', '古代言情', 1), ('女频', '现代言情', 2), ('女频', '穿越奇情', 3), ('女频', '宫斗宅斗', 4)
ON CONFLICT (work_direction, name) DO NOTHING;
