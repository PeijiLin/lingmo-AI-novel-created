import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  createBookRun: vi.fn(),
  listBookRuns: vi.fn(),
  getBookRun: vi.fn(),
  pauseBookRun: vi.fn(),
  resumeBookRun: vi.fn(),
  cancelBookRun: vi.fn(),
  adoptBookRun: vi.fn(),
  retryRunChapter: vi.fn(),
}))

vi.mock('@/api/wholeBook', () => api)

import { useBookRun } from '../useBookRun'
import type { BookRunDetail, BookRunStatus } from '@/api/wholeBook'

function detail(status: BookRunStatus, version = 3): BookRunDetail {
  return {
    run: {
      id: 31,
      bookId: 8,
      planId: 21,
      planVersion: 2,
      version,
      startOrdinal: 1,
      endOrdinal: 12,
      status,
      trialEnabled: true,
      trialConfirmed: false,
      waitingReason: null,
      detail: null,
      actions: ['pause', 'cancel'],
      successorRunId: null,
    },
    chapters: [],
    totalTokens: 5000,
    usage: { usedTokens: 5000, reservedTokens: 0, uncertainTokens: 0 },
  }
}

describe('useBookRun · M13 整书任务', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    return () => vi.useRealTimers()
  })

  it('恢复时优先取最近非取消任务并拉详情', async () => {
    api.listBookRuns.mockResolvedValue([
      { id: 99, status: 'CANCELLED' },
      { id: 31, status: 'PAUSED' },
    ])
    api.getBookRun.mockResolvedValue(detail('PAUSED'))

    const c = useBookRun(8)
    expect(await c.restore()).toBe(true)
    expect(api.getBookRun).toHaveBeenCalledWith(8, 31)
    expect(c.run.value?.run.status).toBe('PAUSED')
  })

  it('无任务记录时空态返回 false', async () => {
    api.listBookRuns.mockResolvedValue([])
    const c = useBookRun(8)
    expect(await c.restore()).toBe(false)
    expect(c.run.value).toBeNull()
  })

  it('创建携带确认规划版本与幂等键，随后拉详情进入轮询', async () => {
    api.createBookRun.mockResolvedValue({ id: 31 })
    api.getBookRun.mockResolvedValue(detail('RUNNING', 1))

    const c = useBookRun(8)
    await c.create(21, { planVersion: 2, trialEnabled: true, idempotencyKey: 'web-run-e2e' })

    expect(api.createBookRun).toHaveBeenCalledWith(8, {
      planId: 21,
      expectedPlanVersion: 2,
      executionMode: 'WORKFLOW',
      trialEnabled: true,
      idempotencyKey: 'web-run-e2e',
    })

    // RUNNING → 3 秒轮询推进到待确认
    api.getBookRun.mockResolvedValue(detail('WAITING_CONFIRMATION', 2))
    await vi.advanceTimersByTimeAsync(3000)
    expect(c.run.value?.run.status).toBe('WAITING_CONFIRMATION')

    // 待确认仍属活跃态；轮询到 PAUSED 后停止
    api.getBookRun.mockResolvedValue(detail('PAUSED', 3))
    await vi.advanceTimersByTimeAsync(3000)
    expect(c.run.value?.run.status).toBe('PAUSED')
    await vi.advanceTimersByTimeAsync(10_000)
    expect(api.getBookRun).toHaveBeenCalledTimes(3) // create 后 1 + 两轮轮询，静止后不再请求
  })

  it('模式切换携带来源任务与期望版本', async () => {
    api.createBookRun.mockResolvedValue({ id: 32 })
    api.getBookRun.mockResolvedValue(detail('RUNNING', 1))

    const c = useBookRun(8)
    await c.create(21, {
      planVersion: 2,
      executionMode: 'AUTONOMOUS',
      trialEnabled: false,
      idempotencyKey: 'mode-switch-31-AUTONOMOUS',
      sourceRunId: 31,
      expectedSourceVersion: 5,
    })

    expect(api.createBookRun).toHaveBeenCalledWith(8, expect.objectContaining({
      executionMode: 'AUTONOMOUS',
      sourceRunId: 31,
      expectedSourceVersion: 5,
      idempotencyKey: 'mode-switch-31-AUTONOMOUS',
    }))
  })

  it('试写确认透传末章（endOrdinal），版本随预期刷新推进', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 31, status: 'WAITING_CONFIRMATION' }])
    api.getBookRun.mockResolvedValue(detail('WAITING_CONFIRMATION', 5))

    const c = useBookRun(8)
    await c.restore()

    api.resumeBookRun.mockResolvedValue({ id: 31 })
    api.getBookRun.mockResolvedValue(detail('QUEUED', 6))
    await c.resume(6)

    expect(api.resumeBookRun).toHaveBeenCalledWith(8, 31, 5, 6)
    expect(c.run.value?.run.version).toBe(6)
  })

  it('采用成功后刷新任务并返回采用明细', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 31, status: 'READY' }])
    api.getBookRun.mockResolvedValue({
      ...detail('READY', 7),
      chapters: [
        { chapterKey: 'k1', ordinal: 1, status: 'ADOPTED', attempt: 1, continuityReady: true, targetWords: 2500, actualWords: 2400 },
      ],
    })

    const c = useBookRun(8)
    await c.restore()

    api.adoptBookRun.mockResolvedValue({
      runVersion: 8,
      chapters: [{ chapterKey: 'k1', ordinal: 1, candidateId: 81, candidateRevision: 1, draftId: 51, contentRevision: 2 }],
      conflicts: [],
    })
    api.getBookRun.mockResolvedValue(detail('READY', 8))
    const result = await c.adopt([
      { chapterKey: 'k1', candidateId: 81, candidateRevision: 1, draftId: 51, expectedContentRevision: 1 },
    ])

    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 31, 7, [
      { chapterKey: 'k1', candidateId: 81, candidateRevision: 1, draftId: 51, expectedContentRevision: 1 },
    ])
    expect(result.chapters).toHaveLength(1)
    expect(c.run.value?.run.version).toBe(8)
  })

  it('采用冲突（40900）刷新版本后仍抛出原始错误供面板渲染', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 31, status: 'READY' }])
    api.getBookRun.mockResolvedValue(detail('READY', 7))
    api.adoptBookRun.mockRejectedValue(Object.assign(new Error('草稿版本已变化'), {
      code: 40900,
      data: { runVersion: 8, chapters: [], conflicts: [{ type: 'DRAFT_VERSION', ordinal: 1, message: '草稿版本已变化' }] },
    }))
    api.getBookRun.mockResolvedValue(detail('READY', 8))

    const c = useBookRun(8)
    await c.restore()
    await expect(
      c.adopt([{ chapterKey: 'k1', candidateId: 81, candidateRevision: 1, draftId: null, expectedContentRevision: null }]),
    ).rejects.toThrow('草稿版本已变化')
    // 版本已刷新到最新，下一次尝试基于新状态
    expect(c.run.value?.run.version).toBe(8)
  })

  it('章重试携带任务版本，成功后刷新进度', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 31, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(detail('NEEDS_ATTENTION', 4))

    const c = useBookRun(8)
    await c.restore()

    api.retryRunChapter.mockResolvedValue({ id: 31 })
    api.getBookRun.mockResolvedValue(detail('QUEUED', 5))
    await c.retry('k1', { mode: 'REWRITE', reason: '节奏太拖', confirmImpact: true })

    expect(api.retryRunChapter).toHaveBeenCalledWith(8, 31, 'k1', {
      expectedVersion: 4,
      mode: 'REWRITE',
      reason: '节奏太拖',
      confirmImpact: true,
    })
    expect(c.run.value?.run.version).toBe(5)
  })
})
