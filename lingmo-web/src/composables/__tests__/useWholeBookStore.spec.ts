import { beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * useWholeBookStore 单元测试（重构版）：
 * 覆盖原 useBookPlan 的规划生命周期 + 新增任务轮询合并、并行采用与轮询退避。
 */

const api = vi.hoisted(() => ({
  createBookPlan: vi.fn(),
  getBookPlan: vi.fn(),
  editBookPlan: vi.fn(),
  confirmBookPlan: vi.fn(),
  extendBookPlan: vi.fn(),
  refineBookVolume: vi.fn(),
  listBookPlans: vi.fn(),
  // run 侧
  createBookRun: vi.fn(),
  listBookRuns: vi.fn(),
  getBookRun: vi.fn(),
  getRunActivity: vi.fn(),
  pauseBookRun: vi.fn(),
  resumeBookRun: vi.fn(),
  cancelBookRun: vi.fn(),
  adoptBookRun: vi.fn(),
  getRunChapterCandidate: vi.fn(),
  retryRunChapter: vi.fn(),
  getRewriteImpact: vi.fn(),
  respondAuthorRequest: vi.fn(),
  resolvePlanProposal: vi.fn(),
  resolveContinuityIssue: vi.fn(),
  resolveContinuityIssues: vi.fn(),
  getBookReview: vi.fn(),
  getCreationCapabilities: vi.fn(),
  listDirectorDecisions: vi.fn(),
  listExecutionCards: vi.fn(),
  // store 调用：与真实实现语义对齐（信封 code 40400 = 整书功能未启用）
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import { createWholeBookStore } from '../useWholeBookStore'
import type { BookPlanVo, BookRunDetail } from '@/api/wholeBook'

function plan(status: string, version = 1, extra: Partial<BookPlanVo> = {}): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 1,
    version,
    status,
    intent: { synopsis: '雨夜小城的旧邮差', targetTotalWords: 30000, chapterCount: 12, targetChapterWords: 2500 },
    content: { mainPlot: '主线', characterArcs: ['弧光'], endingDirection: '留白', chapters: [], volumes: null },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...extra,
  } as BookPlanVo
}

function runDetail(status = 'RUNNING', extra: Record<string, unknown> = {}): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 2, version: 1,
      startOrdinal: 1, endOrdinal: 3, status, trialEnabled: true, trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'], policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters: [
      { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, continuityReady: true, targetWords: 2500, actualWords: 2400 },
      { chapterKey: 'k2', ordinal: 2, status: 'READY', attempt: 1, candidateId: 12, continuityReady: true, targetWords: 2500, actualWords: 2500 },
    ],
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

describe('useWholeBookStore · 整书统一状态机', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  })

  it('生成规划持久化 planId，GENERATING 进入 3 秒统一轮询并推进到 DRAFT', async () => {
    vi.useFakeTimers()
    try {
      api.createBookPlan.mockResolvedValue(plan('GENERATING'))
      api.getBookPlan
        .mockResolvedValueOnce(plan('GENERATING', 1))
        .mockResolvedValueOnce(plan('DRAFT', 2))

      const store = createWholeBookStore(8)
      await store.generatePlan({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

      expect(api.createBookPlan).toHaveBeenCalledWith(8, { intent: expect.anything(), sourcePlanId: null })
      expect(store.plan.value?.status).toBe('GENERATING')
      expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBe('31')

      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(1)

      await vi.advanceTimersByTimeAsync(3000)
      expect(store.plan.value?.status).toBe('DRAFT')

      await vi.advanceTimersByTimeAsync(10_000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('活跃任务轮询单 tick 合并拉取 run 详情与活动流', async () => {
    vi.useFakeTimers()
    try {
      api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
      api.getBookRun.mockResolvedValue(runDetail('RUNNING'))

      const store = createWholeBookStore(8)
      await store.init()

      expect(api.getBookRun).toHaveBeenCalledTimes(1)
      expect(api.getRunActivity).toHaveBeenCalledTimes(1)

      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookRun).toHaveBeenCalledTimes(2)
      expect(api.getRunActivity).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('轮询连续失败指数退避（3s→6s→12s），成功后复位', async () => {
    vi.useFakeTimers()
    try {
      api.createBookPlan.mockResolvedValue(plan('GENERATING'))
      api.getBookPlan.mockRejectedValue(new Error('网络异常'))

      const store = createWholeBookStore(8)
      await store.generatePlan({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(1)
      expect(store.reconnecting.value).toBe(true)

      // 退避到 6s：3s 处不应有第二次调用
      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(2)

      // 退避到 12s
      await vi.advanceTimersByTimeAsync(9000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(2)
      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookPlan).toHaveBeenCalledTimes(3)

      // 恢复成功：退避复位回 3s 节拍
      api.getBookPlan.mockResolvedValueOnce(plan('DRAFT', 3))
      await vi.advanceTimersByTimeAsync(24_000)
      expect(store.plan.value?.status).toBe('DRAFT')
      expect(store.reconnecting.value).toBe(false)
    } finally {
      vi.useRealTimers()
    }
  })

  it('批量采用：候选绑定信息并行拉取（Promise.all 而非串行）', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail('PAUSED'))
    api.getRunChapterCandidate.mockImplementation(async () => ({ id: 11, draftId: 51, expectedContentRevision: 1 }))
    api.adoptBookRun.mockResolvedValue({
      chapters: [{ ordinal: 1 }, { ordinal: 2 }],
      conflicts: [],
    })

    const store = createWholeBookStore(8)
    await store.init()
    store.selectedOrdinals.value = [1, 2]
    await store.adoptSelected()

    expect(api.getRunChapterCandidate).toHaveBeenCalledTimes(2)
    expect(api.adoptBookRun).toHaveBeenCalledWith(
      8,
      7,
      1,
      expect.arrayContaining([
        expect.objectContaining({ chapterKey: 'k1', draftId: 51 }),
        expect.objectContaining({ chapterKey: 'k2', draftId: 51 }),
      ]),
    )
    expect(store.selectedOrdinals.value).toEqual([])
  })

  it('保存草稿携带乐观锁版本，冲突向上抛出保持旧版本', async () => {
    api.createBookPlan.mockResolvedValue(plan('DRAFT'))
    api.editBookPlan.mockRejectedValue(Object.assign(new Error('规划版本已变更'), { code: 40900 }))

    const store = createWholeBookStore(8)
    await store.generatePlan({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    await expect(store.saveDraft({ mainPlot: '并发稿' })).rejects.toThrow('规划版本已变更')
    expect(store.plan.value?.version).toBe(1)
  })

  it('扩展规划携带确认版版本号并持久化新 planId', async () => {
    api.createBookPlan.mockResolvedValue(plan('CONFIRMED', 3))
    api.extendBookPlan.mockResolvedValue({ ...plan('GENERATING', 1), id: 33 })

    const store = createWholeBookStore(8)
    await store.generatePlan({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })
    await store.extendPlan(12, 2500)

    expect(api.extendBookPlan).toHaveBeenCalledWith(8, 31, {
      expectedVersion: 3,
      additionalChapters: 12,
      targetChapterWords: 2500,
    })
    expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBe('33')
  })

  it('恢复：localStorage 失效时从服务端列表恢复最近确认版，计划与任务并行', async () => {
    api.listBookPlans.mockResolvedValue([
      { id: 30, revision: 1, status: 'DRAFT', version: 1, startOrdinal: 1, chapterCount: 12, endOrdinal: 12 },
      { id: 31, revision: 2, status: 'CONFIRMED', version: 2, startOrdinal: 1, chapterCount: 12, endOrdinal: 12 },
    ])
    api.getBookPlan.mockResolvedValue(plan('CONFIRMED'))
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12 })

    const store = createWholeBookStore(8)
    await store.init()

    expect(api.getBookPlan).toHaveBeenCalledWith(8, 31)
    expect(store.plan.value?.status).toBe('CONFIRMED')
    expect(store.planError.value).toBeNull()
  })

  it('规划恢复 40400（功能未启用）时置 unavailable，面板据此收起', async () => {
    api.listBookPlans.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400 }))
    api.listBookRuns.mockResolvedValue([])

    const store = createWholeBookStore(8)
    await store.init()

    expect(store.unavailable.value).toBe(true)
    expect(store.planError.value).toBeNull()
  })

  it('规划加载失败（非 40400）时记录 planError 且不误判功能关闭', async () => {
    api.listBookPlans.mockRejectedValue(new Error('规划服务不可用'))
    api.listBookRuns.mockResolvedValue([])

    const store = createWholeBookStore(8)
    await store.init()

    expect(store.unavailable.value).toBe(false)
    expect(store.planError.value).toBe('规划服务不可用')
  })

  it('待裁定扫描：并行拉取各章候选并汇总非通过项', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'WAITING_CONFIRMATION' }])
    api.getBookRun.mockResolvedValue(runDetail('WAITING_CONFIRMATION'))
    api.getRunChapterCandidate.mockImplementation(async (_bookId, _runId, chapterKey) => ({
      id: chapterKey === 'k1' ? 11 : 12,
      revision: 1,
      continuity: {
        report: {
          checks: [
            { checkId: `${chapterKey}-c1`, kind: 'TIMELINE', description: '时间线存疑', verdict: 'UNKNOWN' },
            { checkId: `${chapterKey}-c2`, kind: 'POV', description: '视角漂移', verdict: 'PASS' },
          ],
        },
      },
    }))

    const store = createWholeBookStore(8)
    await store.init()
    await store.scanIssues()

    expect(api.getRunChapterCandidate).toHaveBeenCalledTimes(2)
    expect(store.pendingChecks.value).toHaveLength(2)
    expect(store.pendingChecks.value[0]).toMatchObject({ chapterKey: 'k1', checkId: 'k1-c1' })
  })
})
