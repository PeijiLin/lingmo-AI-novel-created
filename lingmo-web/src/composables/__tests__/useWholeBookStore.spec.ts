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
  adoptionConflicts: vi.fn(() => null),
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
  listRunIssues: vi.fn(),
  // store 调用：与真实实现语义对齐（信封 code 40400 = 整书功能未启用）
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
const streamMock = vi.hoisted(() => {
  let latestOnEvent: ((ev: unknown) => void) | null = null
  let latestOnOpen: (() => void) | null = null
  let latestFail: ((err: Error) => void) | null = null
  return {
    streamBookRun: vi.fn((_bookId: number, _runId: number, onEvent: (ev: unknown) => void, opts?: { onOpen?: () => void }) => {
      latestOnEvent = onEvent
      latestOnOpen = opts?.onOpen ?? null
      return new Promise<void>((_resolve, reject) => {
        latestFail = reject
      })
    }),
    emit: (ev: unknown) => latestOnEvent?.(ev),
    open: () => latestOnOpen?.(),
    fail: (err: Error) => latestFail?.(err),
    reset: () => {
      latestOnEvent = null
      latestOnOpen = null
      latestFail = null
    },
  }
})
vi.mock('@/api/wholeBookStream', () => ({ streamBookRun: streamMock.streamBookRun }))
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import { createWholeBookStore } from '../useWholeBookStore'
import { toast } from '@/composables/useToast'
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

function spinePlan(id = 31, extra: Partial<BookPlanVo> = {}): BookPlanVo {
  const base = plan('CONFIRMED', 2, { id, ...extra })
  if (!extra.content) {
    base.content = {
      mainPlot: '主线',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 4, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '目标1', plotTurn: '转折1', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '目标2', plotTurn: '转折2', targetWords: 2500 },
        { chapterKey: 'k3', title: '灯下故人', objective: '目标3', plotTurn: '转折3', targetWords: 2500 },
        { chapterKey: 'k4', title: '渡船', objective: '目标4', plotTurn: '转折4', targetWords: 2500 },
      ],
    }
  }
  return base
}

function chapter(ordinal: number, status: string, extra: Record<string, unknown> = {}) {
  return {
    chapterKey: `k${ordinal}`,
    ordinal,
    status,
    attempt: 1,
    continuityReady: status === 'READY',
    targetWords: 2500,
    actualWords: 0,
    ...(status === 'READY' ? { candidateId: 10 + ordinal } : {}),
    ...extra,
  }
}

function spineRun(
  chapters: ReturnType<typeof chapter>[],
  status = 'PAUSED',
  summary: Record<string, unknown> = {},
): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 2, version: 1,
      startOrdinal: 1, endOrdinal: 4, status, trialEnabled: false, trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'], policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...summary,
    },
    chapters,
    totalTokens: 0,
    usage: { usedTokens: 0, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as unknown as BookRunDetail
}

describe('useWholeBookStore · 整书统一状态机', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    streamMock.reset()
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

  it('保存草稿失败时提示错误并向上抛出', async () => {
    api.createBookPlan.mockResolvedValue(plan('DRAFT'))
    api.editBookPlan.mockRejectedValue(new Error('保存服务异常'))

    const store = createWholeBookStore(8)
    await store.generatePlan({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    await expect(store.saveDraft({ mainPlot: '并发稿' })).rejects.toThrow('保存服务异常')
    expect(toast.error).toHaveBeenCalledWith('保存规划失败', '保存服务异常')
  })

  it('确认规划被服务端拒绝时提示真实原因并保持草稿状态', async () => {
    api.createBookPlan.mockResolvedValue(plan('DRAFT'))
    api.editBookPlan.mockResolvedValue(plan('DRAFT', 2))
    api.confirmBookPlan.mockRejectedValue(
      Object.assign(new Error('续写前文已变化，请基于最新正文重新规划'), { code: 40900 }),
    )

    const store = createWholeBookStore(8)
    await store.generatePlan({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    await expect(store.confirmPlan({ mainPlot: '并发稿' })).rejects.toThrow('续写前文已变化')
    expect(api.confirmBookPlan).toHaveBeenCalledWith(8, 31, 2)
    expect(store.plan.value?.status).toBe('DRAFT')
    expect(toast.error).toHaveBeenCalledWith('确认规划失败', '续写前文已变化，请基于最新正文重新规划')
    expect(toast.warning).not.toHaveBeenCalled()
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

  it('重写授权保留作者备注并随答复提交', async () => {
    const detail = runDetail('WAITING_CONFIRMATION')
    detail.pending = {
      authorRequest: {
        id: 1,
        runId: 7,
        requestId: 'req-rewrite-1',
        requestType: 'REWRITE_AUTHORIZATION',
        originRole: 'DIRECTOR',
        question: '第 12 章不满意，是否换版重写？',
        status: 'PENDING',
        version: 3,
        candidateId: 11,
        createdAt: '2026-12-19T10:00:00',
      },
    }
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'WAITING_CONFIRMATION' }])
    api.getBookRun.mockResolvedValue(detail)
    api.respondAuthorRequest.mockResolvedValue({})

    const store = createWholeBookStore(8)
    await store.init()
    const ok = await store.decideRequest('APPROVE', '只改结尾，保留主线')

    expect(ok).toBe(true)
    expect(api.respondAuthorRequest).toHaveBeenCalledWith(
      8,
      7,
      'req-rewrite-1',
      expect.objectContaining({ replyType: 'APPROVE', text: '只改结尾，保留主线', expectedVersion: 3 }),
    )
  })

  it('卡点提交版本冲突：立即刷新运行详情而不是等轮询，并保留失败返回', async () => {
    const detail = runDetail('WAITING_CONFIRMATION')
    detail.pending = {
      authorRequest: {
        id: 1,
        runId: 7,
        requestId: 'req-conflict-1',
        requestType: 'QUESTION',
        originRole: 'DIRECTOR',
        question: '主角的名字用哪个？',
        status: 'PENDING',
        version: 3,
        createdAt: '2026-12-19T10:00:00',
      },
    }
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'WAITING_CONFIRMATION' }])
    api.getBookRun.mockResolvedValue(detail)
    api.respondAuthorRequest.mockRejectedValue(new Error('作者请求版本已变化，请刷新后重试'))

    const store = createWholeBookStore(8)
    await store.init()
    const before = api.getBookRun.mock.calls.length
    const ok = await store.answerRequest('用林川')

    expect(ok).toBe(false)
    expect(api.getBookRun.mock.calls.length).toBeGreaterThan(before)
  })

  it('暂停态回前台：visibilitychange 补拉运行详情对齐其他页签的推进', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail('PAUSED'))

    const store = createWholeBookStore(8)
    await store.init()
    await new Promise((r) => setTimeout(r, 30))
    expect(store.run.value?.run.version).not.toBe(99)

    // 其他页签已把版本推进到 99；本页签回前台应补拉对齐
    const advanced = runDetail('PAUSED')
    advanced.run.version = 99
    api.getBookRun.mockResolvedValue(advanced)
    document.dispatchEvent(new Event('visibilitychange'))
    await new Promise((r) => setTimeout(r, 30))

    expect(store.run.value?.run.version).toBe(99)
  })

  it('待裁定扫描：调用轻量 listRunIssues 接口汇总非通过项', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'WAITING_CONFIRMATION' }])
    api.getBookRun.mockResolvedValue(runDetail('WAITING_CONFIRMATION'))
    api.listRunIssues.mockResolvedValue([
      { chapterOrdinal: 1, chapterKey: 'k1', candidateId: 11, candidateRevision: 1, checkId: 'k1-c1', kind: 'TIMELINE', description: '时间线存疑', verdict: 'UNKNOWN', reason: null },
      { chapterOrdinal: 2, chapterKey: 'k2', candidateId: 12, candidateRevision: 1, checkId: 'k2-c1', kind: 'TIMELINE', description: '时间线存疑', verdict: 'UNKNOWN', reason: null },
    ])

    const store = createWholeBookStore(8)
    await store.init()
    await store.scanIssues()

    expect(api.listRunIssues).toHaveBeenCalledWith(8, 7)
    expect(api.getRunChapterCandidate).not.toHaveBeenCalled()
    expect(store.pendingChecks.value).toHaveLength(2)
    expect(store.pendingChecks.value[0]).toMatchObject({ chapterKey: 'k1', checkId: 'k1-c1' })
    expect(store.totalPendingContinuity.value).toBe(2)
  })

  it('旧版规划：按 run.planId 拉取 runPlan 并缓存，不覆盖当前查看的 plan', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '32')
    const current = spinePlan(32, { revision: 4, version: 5 })
    current.content!.chapters![0].title = '新版铜铃'
    const old = spinePlan(31, { revision: 2, version: 2 })
    old.content!.chapters![0].title = '旧版铜铃'
    api.getBookPlan.mockImplementation(async (_bookId: number, planId: number) => (planId === 32 ? current : old))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(spineRun(
      [chapter(1, 'ADOPTED'), chapter(2, 'READY')],
      'PAUSED',
      { planId: 31, planVersion: 2 },
    ))

    const store = createWholeBookStore(8)
    await store.init()

    expect(api.getBookPlan).toHaveBeenCalledWith(8, 32)
    expect(api.getBookPlan).toHaveBeenCalledWith(8, 31)
    expect(store.plan.value?.id).toBe(32)
    expect(store.runPlan.value?.id).toBe(31)
    expect(store.spinePlan.value?.id).toBe(31)
    expect(store.planSpine.value[0].chapters[0].title).toBe('旧版铜铃')
    expect(store.plan.value?.content?.chapters?.[0]?.title).toBe('新版铜铃')

    await store.refreshRun()
    expect(api.getBookPlan.mock.calls.filter((call) => call[1] === 31)).toHaveLength(1)

    api.createBookRun.mockResolvedValue({ id: 9, status: 'QUEUED' })
    api.getBookRun.mockResolvedValue(spineRun(
      [chapter(1, 'READY')],
      'QUEUED',
      { id: 9, planId: 31, planVersion: 2 },
    ))
    await store.createRun({ trialEnabled: false, executionMode: 'WORKFLOW', mode: 'STANDARD' })
    expect(api.getBookPlan.mock.calls.filter((call) => call[1] === 31)).toHaveLength(2)
  })

  it('默认选中按卡点 → 待采用 → 进行中 → 待写优先级定位', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(spinePlan(31))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(spineRun([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
      chapter(3, 'NEEDS_ATTENTION'),
      chapter(4, 'PENDING'),
    ], 'PAUSED'))

    const store = createWholeBookStore(8)
    await store.init()
    expect(store.selectedOrdinal.value).toBe(3)
  })

  it('轮询刷新按章序保持选中，不重置回默认章', async () => {
    vi.useFakeTimers()
    try {
      localStorage.setItem('guest:lingmo:book-plan:8', '31')
      api.getBookPlan.mockResolvedValue(spinePlan(31))
      api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
      api.getBookRun.mockResolvedValue(spineRun([
        chapter(1, 'ADOPTED'),
        chapter(2, 'READY'),
        chapter(3, 'RUNNING'),
      ], 'RUNNING'))

      const store = createWholeBookStore(8)
      await store.init()
      expect(store.selectedOrdinal.value).toBe(2)
      expect(store.selectOrdinal(3)).toBe(true)

      api.getBookRun.mockResolvedValue(spineRun([
        chapter(1, 'ADOPTED'),
        chapter(2, 'ADOPTED'),
        chapter(3, 'READY'),
      ], 'RUNNING'))
      await vi.advanceTimersByTimeAsync(3000)
      expect(store.selectedOrdinal.value).toBe(3)
    } finally {
      vi.useRealTimers()
    }
  })

  it('选中章移出任务范围时回落默认并给出一次定位提示', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(spinePlan(31))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValueOnce(spineRun([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
    ], 'PAUSED'))
    api.getBookRun.mockResolvedValueOnce(spineRun([
      chapter(1, 'ADOPTED'),
    ], 'PAUSED', { startOrdinal: 1, endOrdinal: 1 }))

    const store = createWholeBookStore(8)
    await store.init()
    expect(store.selectedOrdinal.value).toBe(2)

    await store.refreshRun()
    expect(store.selectedOrdinal.value).toBe(1)
    expect(store.selectionNotice.value).toBe('所选章不在本次任务范围，已定位到第 1 章')
  })

  it('深链章序合法即选中，非法或范围外忽略且不产生提示', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(spinePlan(31))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(spineRun([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
      chapter(3, 'RUNNING'),
    ], 'PAUSED', { startOrdinal: 1, endOrdinal: 3 }))

    const store = createWholeBookStore(8)
    await store.init()
    expect(store.selectedOrdinal.value).toBe(2)

    expect(store.applyDeepLinkChapter('3')).toBe(true)
    expect(store.selectedOrdinal.value).toBe(3)
    expect(store.applyDeepLinkChapter('abc')).toBe(false)
    expect(store.applyDeepLinkChapter('99')).toBe(false)
    expect(store.applyDeepLinkChapter('4')).toBe(false)
    expect(store.applyDeepLinkChapter('0')).toBe(false)
    expect(store.selectedOrdinal.value).toBe(3)
    expect(store.selectionNotice.value).toBeNull()
  })

  it('单章采用：只提交当前章候选绑定，失败时记录内联错误', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(spinePlan(31))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(spineRun([chapter(1, 'READY'), chapter(2, 'READY')], 'PAUSED'))
    api.getRunChapterCandidate.mockResolvedValue({ id: 11, draftId: 51, expectedContentRevision: 1 })
    api.adoptBookRun.mockResolvedValue({ chapters: [{ ordinal: 1 }], conflicts: [] })

    const store = createWholeBookStore(8)
    await store.init()
    const first = store.run.value!.chapters[0]
    await store.adoptChapter(first)

    expect(api.getRunChapterCandidate).toHaveBeenCalledTimes(1)
    expect(api.getRunChapterCandidate).toHaveBeenCalledWith(8, 7, 'k1')
    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 7, 1, [
      expect.objectContaining({ chapterKey: 'k1', candidateId: 11, draftId: 51 }),
    ])
    expect(store.chapterActionError.value).toBeNull()

    api.adoptBookRun.mockRejectedValueOnce(new Error('阅读进度已变化'))
    await store.adoptChapter(store.run.value!.chapters[1])
    expect(store.chapterActionError.value).toBe('阅读进度已变化')
  })

  it('打开候选章按章幂等加载正文，加载失败保留内联错误', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(spinePlan(31))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(spineRun([chapter(1, 'READY'), chapter(2, 'READY')], 'PAUSED'))
    api.getRunChapterCandidate.mockResolvedValue({ id: 11, revision: 1, text: '铜铃正文', snapshotId: 1, fingerprint: 'f' })

    const store = createWholeBookStore(8)
    await store.init()
    const first = store.run.value!.chapters[0]
    await store.openChapter(first)

    expect(store.candidate.value?.text).toBe('铜铃正文')
    expect(store.openOrdinal.value).toBe(1)
    await store.openChapter(first)
    expect(api.getRunChapterCandidate).toHaveBeenCalledTimes(1)

    api.getRunChapterCandidate.mockRejectedValueOnce(new Error('候选稿读取失败'))
    await store.openChapter(store.run.value!.chapters[1])
    expect(store.candidate.value).toBeNull()
    expect(store.chapterActionError.value).toBe('候选稿读取失败')
  })

  it('换版重试失败保留输入与重写框，成功才关闭', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(spinePlan(31))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(spineRun([chapter(1, 'READY')], 'PAUSED'))
    api.retryRunChapter.mockRejectedValueOnce(new Error('任务版本过期'))

    const store = createWholeBookStore(8)
    await store.init()
    store.rewrite.chapterKey = 'k1'
    store.rewrite.reason = '节奏太拖'
    await store.confirmRewrite()

    expect(store.chapterActionError.value).toBe('任务版本过期')
    expect(store.rewrite.chapterKey).toBe('k1')
    expect(store.rewrite.reason).toBe('节奏太拖')

    api.retryRunChapter.mockResolvedValueOnce({})
    await store.confirmRewrite()
    expect(api.retryRunChapter).toHaveBeenCalledWith(8, 7, 'k1', expect.objectContaining({
      mode: 'REWRITE', reason: '节奏太拖', confirmImpact: true, candidateId: 11,
    }))
    expect(store.rewrite.chapterKey).toBe('')
  })

  it('SSE 连接后轮询降频至 30s，断开重连立即恢复 3s；todo/conflict/chapter_done 触发对应联动', async () => {
    vi.useFakeTimers()
    try {
      localStorage.setItem('guest:lingmo:book-plan:8', '31')
      api.getBookPlan.mockResolvedValue(spinePlan(31))
      api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
      api.getBookRun.mockResolvedValue(spineRun([chapter(1, 'RUNNING'), chapter(2, 'PENDING')], 'RUNNING'))
      api.listRunIssues.mockResolvedValue([
        { chapterOrdinal: 1, chapterKey: 'k1', candidateId: 11, candidateRevision: 1, checkId: 'c1', verdict: 'CONFLICT' },
      ])
      api.getRunChapterCandidate.mockResolvedValue({ id: 11, revision: 1, text: '新稿', snapshotId: 1, fingerprint: 'f' })

      const store = createWholeBookStore(8)
      await store.init()
      expect(streamMock.streamBookRun).toHaveBeenCalledTimes(1)
      expect(api.getBookRun).toHaveBeenCalledTimes(1)

      // SSE 收到首帧 snapshot 才进入 connected：3s 不触发轮询，30s 触发安全对账
      streamMock.open()
      expect(store.streamState.value).toBe('idle')
      streamMock.emit({ type: 'snapshot', data: { runId: 7, ts: 0, chapters: [] } })
      await Promise.resolve()
      expect(store.streamState.value).toBe('connected')
      await vi.advanceTimersByTimeAsync(29_999)
      expect(api.getBookRun).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(1)
      expect(api.getBookRun).toHaveBeenCalledTimes(2)

      // SSE todo：递增 dialogueRefreshTick 并刷新 run
      const beforeTodo = api.getBookRun.mock.calls.length
      streamMock.emit({ type: 'todo', data: { runId: 7, ts: 1, kind: 'AUTHOR_REQUEST', id: 'r1', summary: '待确认' } })
      await Promise.resolve()
      expect(store.dialogueRefreshTick.value).toBe(1)
      expect(api.getBookRun.mock.calls.length).toBeGreaterThan(beforeTodo)

      // SSE conflict：调用轻量 listRunIssues 并更新 pendingChecks
      streamMock.emit({ type: 'conflict', data: { runId: 7, ts: 2, chapterKey: 'k1', ordinal: 1, summary: '冲突', issueCount: 1 } })
      await Promise.resolve()
      await Promise.resolve()
      expect(api.listRunIssues).toHaveBeenCalledWith(8, 7)
      expect(store.pendingChecks.value).toHaveLength(1)

      // SSE chapter_done（选中章）：刷新 run 并打开最新候选
      api.getBookRun.mockResolvedValue(spineRun([chapter(1, 'READY'), chapter(2, 'PENDING')], 'RUNNING'))
      streamMock.emit({ type: 'chapter_done', data: { runId: 7, ts: 3, chapterKey: 'k1', ordinal: 1, status: 'READY', candidateId: 11, actualWords: 2000 } })
      for (let i = 0; i < 10; i++) await Promise.resolve()
      expect(api.getRunChapterCandidate).toHaveBeenCalledWith(8, 7, 'k1')

      // SSE 断开重连：立即恢复 3s 轮询
      const beforeDrop = api.getBookRun.mock.calls.length
      streamMock.fail(new Error('dropped'))
      await Promise.resolve()
      await Promise.resolve()
      expect(store.streamState.value).toBe('reconnecting')
      await vi.advanceTimersByTimeAsync(3000)
      expect(api.getBookRun.mock.calls.length).toBeGreaterThan(beforeDrop)
    } finally {
      vi.useRealTimers()
    }
  })

  it('totalPendingContinuity 优先汇总章节 pendingContinuityCount', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(
      spineRun([
        chapter(1, 'READY', { pendingContinuityCount: 2 }),
        chapter(2, 'READY', { pendingContinuityCount: 1 }),
      ]),
    )
    const store = createWholeBookStore(8)
    await store.init()
    expect(store.totalPendingContinuity.value).toBe(3)
  })

  it('SSE 突发 conflict 与 todo 事件在 250ms 窗口内按首沿+尾沿合并刷新请求', async () => {
    vi.useFakeTimers()
    try {
      localStorage.setItem('guest:lingmo:book-plan:8', '31')
      api.getBookPlan.mockResolvedValue(spinePlan(31))
      api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
      api.getBookRun.mockResolvedValue(spineRun([chapter(1, 'RUNNING')], 'RUNNING'))
      api.listRunIssues.mockResolvedValue([])

      const store = createWholeBookStore(8)
      await store.init()
      streamMock.open()
      streamMock.emit({ type: 'snapshot', data: { runId: 7, ts: 0, chapters: [] } })
      const baseRunCalls = api.getBookRun.mock.calls.length
      const baseIssueCalls = api.listRunIssues.mock.calls.length

      for (let i = 0; i < 4; i++) {
        streamMock.emit({ type: 'conflict', data: { runId: 7, ts: i, chapterKey: 'k1', ordinal: 1, summary: '冲突', issueCount: 1 } })
        streamMock.emit({ type: 'todo', data: { runId: 7, ts: i, kind: 'AUTHOR_REQUEST', id: `r${i}`, summary: '待办' } })
      }
      await Promise.resolve()
      expect(api.getBookRun.mock.calls.length - baseRunCalls).toBe(1)
      expect(api.listRunIssues.mock.calls.length - baseIssueCalls).toBe(1)

      await vi.advanceTimersByTimeAsync(250)
      expect(api.getBookRun.mock.calls.length - baseRunCalls).toBe(2)
      expect(api.listRunIssues.mock.calls.length - baseIssueCalls).toBe(2)
    } finally {
      vi.useRealTimers()
    }
  })
})
