-- T5 展示治理：测试书标记（发现/搜索/排行/作者公开页默认排除 is_test=1）
-- 应在部署展示过滤代码前执行；幂等，可重复运行（先清零再按规则回填，可反复纠偏）。
--
-- 回填规则（内容感知，审计实测教训：早先一版仅按作者名 qa_% 匹配，
-- 误伤了有真实内容的 qa_novel 系书籍、却漏掉「QA甲笔名」）：
--   A. 标记型标题/简介（脚本探针、QA 命名、SSE 试点）：无条件标记；
--   B. QA 系署名且字数 < 500 的桩书：标记（有真实内容的 QA 署名书保留展示）。

ALTER TABLE book_info
    ADD COLUMN IF NOT EXISTS is_test SMALLINT NOT NULL DEFAULT 0;

UPDATE book_info SET is_test = 0 WHERE is_test <> 0;

-- A：标记型（不论字数）
UPDATE book_info SET is_test = 1
WHERE is_deleted = 0 AND (
       book_name LIKE '%<script%'
    OR book_name LIKE '%onerror%'
    OR book_name LIKE '%<img%'
    OR book_name LIKE '%<svg%'
    OR book_name LIKE 'QA-%'
    OR book_name LIKE 'QA_%'
    OR book_name LIKE '%QA-XSS%'
    OR book_name LIKE '%探针%'
    OR book_name LIKE 'SSE 试点%'
    OR book_desc LIKE '%<script%'
    OR book_desc LIKE '%__QA_XSS%'
);

-- B：QA 系署名的短桩书（借助字数门槛保住有真实内容的书）
UPDATE book_info SET is_test = 1
WHERE is_deleted = 0 AND is_test = 0
  AND COALESCE(word_count, 0) < 500
  AND (
       author_name LIKE 'QA%'
    OR author_name LIKE 'qa_%'
    OR author_name LIKE 'uploadprobe%'
    OR author_name LIKE 'browserqa%'
    OR author_name LIKE 'qb_%'
  );
