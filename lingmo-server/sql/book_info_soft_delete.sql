-- book_info.is_deleted: 作品软删除（A3 删除/归档作品）
--
-- 背景（基础功能补全工作清单 A3）：此前系统没有任何删除作品的入口，误建的废书会永久
-- 占用工作台与发现页。本迁移为 book_info 增加逻辑删除列；知识库、World State、成本账本
-- 等外键仍引用 bookId，故不做物理删除，仅作者侧与公开展示侧整体隐藏。
--
-- 行为：MyBatis-Plus @TableLogic（BookInfo.isDeleted）会为所有查询自动追加
-- is_deleted = 0，removeById 自动改为 UPDATE is_deleted = 1。
-- 生效面：发现页分页/榜单、我的作品列表、书目详情（删除后 404）、书架联表展示全部过滤。
--
-- 前置：book_info 表已存在。
-- 幂等：列已存在时跳过。
-- 回滚：见文末注释（该列删除后，已删除的书将重新出现——恢复前请确认业务可接受）。

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'book_info'
          AND column_name = 'is_deleted'
    ) THEN
        ALTER TABLE public.book_info
            ADD COLUMN is_deleted integer NOT NULL DEFAULT 0;
        COMMENT ON COLUMN public.book_info.is_deleted IS '逻辑删除：0-正常 1-已删除（作者侧与展示侧隐藏）';
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_book_info_is_deleted
    ON public.book_info (is_deleted);

-- 回滚（手工执行，默认注释）：
-- DROP INDEX IF EXISTS public.idx_book_info_is_deleted;
-- ALTER TABLE public.book_info DROP COLUMN IF EXISTS is_deleted;
