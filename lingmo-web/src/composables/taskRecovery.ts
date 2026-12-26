/**
 * SSE 断线恢复（创作链路优化 #8）：同步 SSE 流中断后，服务端管道仍会继续跑完并落 artifact。
 * 后端已在运行中随 stage 事件下发 taskId，前端可凭 taskId 轮询任务终态并取回终稿，
 * 恢复视图而非把断流当失败。
 */
import { queryCreationTask, queryFinalDraft, cancelPipelineTask } from '@/api/pipeline'
import type { CreationTask } from '@/api/types'
import type { StageUsage } from '@/utils/sse'

export interface RecoveredTask {
  status: 'COMPLETED' | 'FAILED' | 'CANCELLED'
  /** COMPLETED 时从服务端取回的终稿正文（取回失败为 undefined，调用方沿用当前缓冲） */
  text?: string
  degraded?: boolean
  usage?: StageUsage | null
  error?: string
}

export interface RecoverOptions {
  /** 轮询间隔（默认 3s，与异步任务轮询一致） */
  intervalMs?: number
  /** 总等待上限（默认 10 分钟，与异步任务轮询一致） */
  timeoutMs?: number
  /** 取消判定：用户主动中止 / 新 run 接管时停止轮询并返回 null */
  isCancelled?: () => boolean
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

/** 由任务终态折算用量展示（useAiCreation 轮询/恢复共用同一口径） */
export function usageFromTask(task: CreationTask): StageUsage | null {
  return task.totalTokens
    ? { stages: 0, totalTokens: task.totalTokens, elapsedMs: task.elapsedMs ?? 0 }
    : null
}

/** 协作式取消通知：mock/网络异常静默，不影响本地中止行为 */
export function cancelTaskQuietly(taskId: number): void {
  try {
    void Promise.resolve(cancelPipelineTask(taskId)).catch(() => undefined)
  } catch {
    /* 同步异常（mock 缺导出/客户端初始化失败）同样不得阻断本地中止 */
  }
}

/**
 * 凭 taskId 轮询任务终态：
 * - COMPLETED → 尽力取回服务端终稿（`/pipeline/task/{id}/draft`），取回失败仍返回完成态；
 * - FAILED / CANCELLED → 返回终态与错误信息；
 * - 超时或被取消 → 返回 null（调用方回退原有失败处理）。
 * 轮询瞬时失败容忍，下一轮重试。
 */
export async function recoverTaskFromServer(
  taskId: number,
  options: RecoverOptions = {},
): Promise<RecoveredTask | null> {
  const intervalMs = options.intervalMs ?? 3000
  const timeoutMs = options.timeoutMs ?? 10 * 60 * 1000
  const maxIntervalMs = 15_000
  const deadline = Date.now() + timeoutMs
  let interval = intervalMs

  while (Date.now() <= deadline) {
    if (options.isCancelled?.()) return null
    try {
      const task = await queryCreationTask(taskId)
      interval = intervalMs // 查询成功重置退避
      if (options.isCancelled?.()) return null
      if (task.status === 'COMPLETED') {
        let text: string | undefined
        try {
          const draft = await queryFinalDraft(taskId)
          text = draft?.text
        } catch {
          // 终稿取回失败：仍报告完成态，由调用方按当前缓冲收尾
        }
        return {
          status: 'COMPLETED',
          text,
          degraded: !!task.degraded,
          usage: usageFromTask(task),
        }
      }
      if (task.status === 'FAILED' || task.status === 'CANCELLED') {
        return {
          status: task.status,
          error: task.error || (task.status === 'CANCELLED' ? '任务已取消' : '任务失败'),
        }
      }
    } catch {
      // 轮询瞬时失败容忍，下轮重试（退避后的间隔）
      interval = Math.min(interval * 1.5, maxIntervalMs)
    }
    await sleep(interval)
  }
  return null
}
