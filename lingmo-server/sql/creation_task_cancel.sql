-- creation_task: 协作式取消标记（POST /api/api/book/create/ai/pipeline/task/{id}/cancel）
--
-- 语义：
--   PENDING 任务被取消 -> 直接置终态 CANCELLED（消费者 CAS 认领失败，不会启动模型调用）；
--   RUNNING 任务被取消 -> 置 cancel_requested=TRUE，pipeline 在下一个阶段边界检测后中止并落 CANCELLED；
--   已产生的阶段产物保留在 creation_stage_artifact。
-- 幂等：列/索引 IF NOT EXISTS。部署读取本列的代码前执行本脚本。

ALTER TABLE creation_task ADD COLUMN IF NOT EXISTS cancel_requested BOOLEAN NOT NULL DEFAULT FALSE;
