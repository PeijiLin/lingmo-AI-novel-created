-- B3 分类贯通：存量作品按 work_direction 回填 category_id / category_name。
-- 背景：建书此前只写 work_direction 文本、categoryId 永为空，发现页分类筛选查不到新建书。
-- 幂等：仅处理 category_id IS NULL 的行；同一方向取 sort 最小、id 最小的一条分类。
-- 执行：psql -v ON_ERROR_STOP=1 -f book_category_backfill.sql
-- 回滚：无字段回滚需求（回填值与分类库一致，可直接再置 NULL）：
--   UPDATE book_info SET category_id = NULL, category_name = NULL WHERE category_id IS NOT NULL;

UPDATE book_info AS b
SET category_id = c.id,
    category_name = c.name,
    update_time = NOW()
FROM book_category AS c
WHERE b.category_id IS NULL
  AND c.id = (
        SELECT id FROM book_category
        WHERE work_direction = b.work_direction
        ORDER BY sort ASC NULLS LAST, id ASC
        LIMIT 1
      );
