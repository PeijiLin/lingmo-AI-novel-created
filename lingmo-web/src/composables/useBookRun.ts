/**
 * 整书任务状态管理（M13）：创建 / 恢复 / 进度轮询 / 暂停恢复取消 / 批量采用 / 章重试
 *
 * 轮询：活跃状态（QUEUED/RUNNING/WAITING_CONFIRMATION/PAUSING/NEEDS_ATTENTION）每 3 秒拉详情；
 * 静止状态（PAUSED/READY/CANCELLED）停止轮询，操作推进后立即刷新一次。
 * 采用 40900 冲突：err.data 携带 conflicts，向上抛出由调用方渲染并自动刷新任务。
 */
import { onBeforeUnmount, readonly, ref } from 'vue'
import {
  adoptBookRun,
  cancelBookRun,
  createBookRun,
  getBookRun,
  listBookRuns,
  pauseBookRun,
  resumeBookRun,
  retryRunChapter,
  type AdoptionSelection,
  type BookAdoptionVo,
  type BookExecutionMode,
  type BookRunDetail,
  type BookRunSummary,
  type ChapterRetryMode,
  type CreationMode,
} from '@/api/wholeBook'

const POLL_INTERVAL_MS = 3000
const ACTIVE_STATUSES = new Set(['QUEUED', 'RUNNING', 'WAITING_CONFIRMATION', 'PAUSING', 'NEEDS_ATTENTION'])

export function useBookRun(bookId: number) {
  const run = ref<BookRunDetail | null>(null)
  const loading = ref(false)
  const creating = ref(false)
  const busy = ref(false)
  const adopting = ref(false)
  const retrying = ref(false)

  let pollTimer: ReturnType<typeof setTimeout> | null = null
  let pollSeq = 0

  function stopPolling() {
    if (pollTimer !== null) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function apply(detail: BookRunDetail) {
    stopPolling()
    run.value = detail
    if (ACTIVE_STATUSES.has(detail.run.status)) {
      schedulePoll()
    }
  }

  function schedulePoll() {
    const seq = ++pollSeq
    pollTimer = setTimeout(async () => {
      pollTimer = null
      if (seq !== pollSeq || !run.value || !ACTIVE_STATUSES.has(run.value.run.status)) return
      try {
        const next = await getBookRun(bookId, run.value.run.id)
        if (seq === pollSeq) apply(next)
      } catch {
        if (seq === pollSeq && run.value && ACTIVE_STATUSES.has(run.value.run.status)) schedulePoll()
      }
    }, POLL_INTERVAL_MS)
  }

  async function refresh(runId: number) {
    apply(await getBookRun(bookId, runId))
  }

  /** 恢复最近非取消任务（无则取最新一条，无任务返回 false 保持空态） */
  async function restore(): Promise<boolean> {
    loading.value = true
    try {
      const summaries = await listBookRuns(bookId, 10)
      const target =
        summaries.find((summary) => summary.status !== 'CANCELLED') ?? summaries[0]
      if (!target) {
        run.value = null
        return false
      }
      await refresh(target.id)
      return true
    } finally {
      loading.value = false
    }
  }

  /** 创建任务后进入轮询（trialEnabled 默认开 → 先试写首章再人工确认） */
  async function create(
    planId: number,
    options?: {
      planVersion?: number
      trialEnabled?: boolean
      idempotencyKey?: string
      executionMode?: BookExecutionMode
      mode?: CreationMode
      endOrdinal?: number
      /** A6 模式切换：来源任务 + 期望版本（后端 seal 来源并复用已采用前缀） */
      sourceRunId?: number
      expectedSourceVersion?: number
    },
  ): Promise<BookRunSummary> {
    creating.value = true
    try {
      const summary = await createBookRun(bookId, {
        planId,
        expectedPlanVersion: options?.planVersion ?? undefined,
        executionMode: options?.executionMode ?? 'WORKFLOW',
        mode: options?.mode,
        ...(options?.endOrdinal != null ? { endOrdinal: options.endOrdinal } : {}),
        ...(options?.sourceRunId != null
          ? { sourceRunId: options.sourceRunId, expectedSourceVersion: options.expectedSourceVersion }
          : {}),
        trialEnabled: options?.trialEnabled ?? true,
        idempotencyKey: options?.idempotencyKey ?? `web-run-${planId}-${Date.now()}`,
      })
      await refresh(summary.id)
      return summary
    } finally {
      creating.value = false
    }
  }

  /** 暂停（RUNNING 先 PAUSING，子任务完成后再停） */
  async function pause(): Promise<void> {
    if (!run.value) throw new Error('尚未创建任务')
    busy.value = true
    try {
      await pauseBookRun(bookId, run.value.run.id, run.value.run.version)
      await refresh(run.value.run.id)
    } finally {
      busy.value = false
    }
  }

  /** 继续；WAITING_CONFIRMATION+TRIAL 时 endOrdinal 用于确认试写并调整末章 */
  async function resume(endOrdinal?: number): Promise<void> {
    if (!run.value) throw new Error('尚未创建任务')
    busy.value = true
    try {
      await resumeBookRun(bookId, run.value.run.id, run.value.run.version, endOrdinal)
      await refresh(run.value.run.id)
    } finally {
      busy.value = false
    }
  }

  /** 取消任务（不可恢复） */
  async function cancel(): Promise<void> {
    if (!run.value) throw new Error('尚未创建任务')
    busy.value = true
    try {
      await cancelBookRun(bookId, run.value.run.id, run.value.run.version)
      await refresh(run.value.run.id)
    } finally {
      busy.value = false
    }
  }

  /**
   * 批量采用：成功返回采用明细（章节稿已落库）；
   * 冲突（40900）抛出携带 conflicts 的 ApiClientError，并刷新任务版本供重试。
   */
  async function adopt(selections: AdoptionSelection[]): Promise<BookAdoptionVo> {
    if (!run.value) throw new Error('尚未创建任务')
    adopting.value = true
    try {
      const result = await adoptBookRun(bookId, run.value.run.id, run.value.run.version, selections)
      await refresh(run.value.run.id)
      return result
    } catch (err) {
      // 冲突或并发：刷新任务版本，让下一次尝试基于最新状态；原始错误继续上抛
      try {
        if (run.value) await refresh(run.value.run.id)
      } catch {
        // 刷新失败不掩盖原始错误
      }
      throw err
    } finally {
      adopting.value = false
    }
  }

  /** 章节重试（EXTRACTION/STEP/REWRITE）；返回后刷新进度 */
  async function retry(
    chapterKey: string,
    request: { candidateId?: number | null; mode?: ChapterRetryMode; reason?: string | null; confirmImpact?: boolean },
  ): Promise<void> {
    if (!run.value) throw new Error('尚未创建任务')
    retrying.value = true
    try {
      await retryRunChapter(bookId, run.value.run.id, chapterKey, {
        ...request,
        expectedVersion: run.value.run.version,
      })
      await refresh(run.value.run.id)
    } finally {
      retrying.value = false
    }
  }

  onBeforeUnmount(stopPolling)

  return {
    run,
    loading: readonly(loading),
    creating: readonly(creating),
    busy: readonly(busy),
    adopting: readonly(adopting),
    retrying: readonly(retrying),
    restore,
    create,
    refresh,
    pause,
    resume,
    cancel,
    adopt,
    retry,
  }
}
