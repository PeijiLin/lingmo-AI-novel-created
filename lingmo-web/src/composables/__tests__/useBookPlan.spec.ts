import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  createBookPlan: vi.fn(),
  getBookPlan: vi.fn(),
  editBookPlan: vi.fn(),
  confirmBookPlan: vi.fn(),
  extendBookPlan: vi.fn(),
  listBookPlans: vi.fn(),
}))

vi.mock('@/api/wholeBook', () => api)

import { useBookPlan } from '../useBookPlan'
import type { BookPlanVo } from '@/api/wholeBook'

function plan(status: string, version = 1): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 1,
    version,
    status,
    intent: {
      synopsis: '雨夜小城的旧邮差',
      targetTotalWords: 30000,
      chapterCount: 12,
      targetChapterWords: 2500,
    },
    content: {
      mainPlot: '主线',
      characterArcs: ['弧光'],
      endingDirection: '留白',
      chapters: [],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
  } as BookPlanVo
}

describe('useBookPlan · M12 整书规划', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.listBookPlans.mockResolvedValue([])
    vi.useFakeTimers()
    return () => vi.useRealTimers()
  })

  it('扩展规划携带确认版版本号并持久化新 planId', async () => {
    api.createBookPlan.mockResolvedValue(plan('CONFIRMED', 3))
    api.extendBookPlan.mockResolvedValue({ ...plan('GENERATING', 1), id: 33 })

    const c = useBookPlan(8)
    await c.generate({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })
    await c.extend(12, 2500)

    expect(api.extendBookPlan).toHaveBeenCalledWith(8, 31, {
      expectedVersion: 3,
      additionalChapters: 12,
      targetChapterWords: 2500,
    })
    expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBe('33')
  })

  it('生成规划会持久化 planId 并立即返回 GENERATING 状态', async () => {
    api.createBookPlan.mockResolvedValue(plan('GENERATING'))

    const c = useBookPlan(8)
    await c.generate({ synopsis: '雨夜小城的旧邮差', targetTotalWords: 30000, chapterCount: 12 })

    expect(api.createBookPlan).toHaveBeenCalledWith(8, {
      intent: { synopsis: '雨夜小城的旧邮差', targetTotalWords: 30000, chapterCount: 12 },
    })
    expect(c.plan.value?.status).toBe('GENERATING')
    expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBe('31')
  })

  it('GENERATING 期间按 3 秒轮询，进入终点状态后停止', async () => {
    api.createBookPlan.mockResolvedValue(plan('GENERATING'))
    api.getBookPlan
      .mockResolvedValueOnce(plan('GENERATING', 1))
      .mockResolvedValueOnce(plan('DRAFT', 2))

    const c = useBookPlan(8)
    await c.generate({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    await vi.advanceTimersByTimeAsync(3000)
    expect(api.getBookPlan).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(3000)
    expect(api.getBookPlan).toHaveBeenCalledTimes(2)
    expect(c.plan.value?.status).toBe('DRAFT')

    // 终点状态后不再调度轮询
    await vi.advanceTimersByTimeAsync(10_000)
    expect(api.getBookPlan).toHaveBeenCalledTimes(2)
  })

  it('轮询单次失败静默重试，不中断生成流程', async () => {
    api.createBookPlan.mockResolvedValue(plan('GENERATING'))
    api.getBookPlan
      .mockRejectedValueOnce(new Error('网络抖动'))
      .mockResolvedValueOnce(plan('DRAFT', 2))

    const c = useBookPlan(8)
    await c.generate({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    await vi.advanceTimersByTimeAsync(3000)
    expect(c.plan.value?.status).toBe('GENERATING')

    await vi.advanceTimersByTimeAsync(3000)
    expect(c.plan.value?.status).toBe('DRAFT')
  })

  it('保存编辑携带乐观锁版本并应用返回的新版本', async () => {
    api.createBookPlan.mockResolvedValue(plan('DRAFT'))
    api.editBookPlan.mockResolvedValue(plan('DRAFT', 2))

    const c = useBookPlan(8)
    await c.generate({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    const next = await c.saveEdits({ mainPlot: '新主线', chapters: [] })
    expect(api.editBookPlan).toHaveBeenCalledWith(8, 31, 1, { mainPlot: '新主线', chapters: [] })
    expect(next.version).toBe(2)
    expect(c.plan.value?.version).toBe(2)
  })

  it('版本冲突向上抛出，本地保持旧版本', async () => {
    api.createBookPlan.mockResolvedValue(plan('DRAFT'))
    api.editBookPlan.mockRejectedValue(Object.assign(new Error('规划版本已变更'), { code: 40900 }))

    const c = useBookPlan(8)
    await c.generate({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })

    await expect(c.saveEdits({ mainPlot: '并发稿' })).rejects.toThrow('规划版本已变更')
    expect(c.plan.value?.version).toBe(1)
  })

  it('确认规划应用 CONFIRMED 终态', async () => {
    api.createBookPlan.mockResolvedValue(plan('DRAFT'))
    api.confirmBookPlan.mockResolvedValue({ ...plan('CONFIRMED'), continuation: { startOrdinal: 3, prefix: [
      { draftId: 1, ordinal: 1, contentRevision: 1 },
      { draftId: 2, ordinal: 2, contentRevision: 1 },
    ], placeholders: [] } })

    const c = useBookPlan(8)
    await c.generate({ synopsis: '简介', targetTotalWords: 30000, chapterCount: 12 })
    await c.confirm()

    expect(api.confirmBookPlan).toHaveBeenCalledWith(8, 31, 1)
    expect(c.plan.value?.status).toBe('CONFIRMED')
    expect(c.plan.value?.continuation.startOrdinal).toBe(3)
  })

  it('恢复时从 localStorage 读取最近规划', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan('CONFIRMED'))

    const c = useBookPlan(8)
    expect(await c.restore()).toBe(true)
    expect(api.getBookPlan).toHaveBeenCalledWith(8, 31)
    expect(c.plan.value?.status).toBe('CONFIRMED')
  })

  it('规划的记录失效（404）时清空存储回到空态', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400 }))

    const c = useBookPlan(8)
    expect(await c.restore()).toBe(false)
    expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBeNull()
    expect(c.plan.value).toBeNull()
  })

  it('未保存过计划时 restore 直接返回空态不强拉', async () => {
    const c = useBookPlan(8)
    expect(await c.restore()).toBe(false)
    expect(api.getBookPlan).not.toHaveBeenCalled()
    expect(api.listBookPlans).toHaveBeenCalledWith(8, 20)
  })

  it('恢复失败时记录 loadError 供面板展示错误态而非空态', async () => {
    api.listBookPlans.mockRejectedValue(new Error('规划服务不可用'))

    const c = useBookPlan(8)
    expect(await c.restore()).toBe(false)
    expect(c.loadError.value).toBe('规划服务不可用')
  })

  it('切换到历史版本会加载详情并更新恢复键', async () => {
    api.getBookPlan.mockResolvedValue({ ...plan('DRAFT'), id: 30 })
    api.listBookPlans.mockResolvedValue([])

    const c = useBookPlan(8)
    await c.switchPlan(30)

    expect(api.getBookPlan).toHaveBeenCalledWith(8, 30)
    expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBe('30')
    expect(c.plan.value?.status).toBe('DRAFT')
  })

  it('localStorage 失效时从服务端列表恢复最近确认版', async () => {
    api.listBookPlans.mockResolvedValue([
      { id: 30, revision: 1, status: 'DRAFT', version: 1, startOrdinal: 1, chapterCount: 12, endOrdinal: 12 },
      { id: 31, revision: 2, status: 'CONFIRMED', version: 2, startOrdinal: 1, chapterCount: 12, endOrdinal: 12 },
    ])
    api.getBookPlan.mockResolvedValue(plan('CONFIRMED'))

    const c = useBookPlan(8)
    expect(await c.restore()).toBe(true)

    expect(api.getBookPlan).toHaveBeenCalledWith(8, 31)
    expect(localStorage.getItem('guest:lingmo:book-plan:8')).toBe('31')
    expect(c.plan.value?.status).toBe('CONFIRMED')
  })
})
