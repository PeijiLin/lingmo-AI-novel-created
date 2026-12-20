import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ listBookRuns: vi.fn(), getBookRun: vi.fn() }))
vi.mock('@/api/wholeBook', () => api)

import { useStudioEntry } from '../useStudioEntry'

function harness(query: Record<string, unknown> = {}) {
  const replace = vi.fn()
  const entry = useStudioEntry(24, { query }, { replace })
  return { ...entry, replace }
}

describe('useStudioEntry · 旧入口跳转编排', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('没有整书任务时不跳转', async () => {
    api.listBookRuns.mockResolvedValue([])
    const { redirectToStudio, replace } = harness()

    expect(await redirectToStudio()).toBe(false)
    expect(replace).not.toHaveBeenCalled()
  })

  it('有任务时按落点规则替换到章节创作台', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 26 }, { id: 20 }])
    api.getBookRun.mockImplementation(async (_bookId: number, runId: number) => ({
      chapters:
        runId === 26
          ? [{ chapterKey: 'k5', ordinal: 5, status: 'PENDING' }]
          : [
              { chapterKey: 'k1', ordinal: 1, status: 'READY' },
              { chapterKey: 'k2', ordinal: 2, status: 'ADOPTED' },
            ],
    }))
    const { redirectToStudio, replace } = harness()

    expect(await redirectToStudio()).toBe(true)
    expect(replace).toHaveBeenCalledWith({
      name: 'chapterStudio',
      params: { bookId: 24, runId: 20, chapterKey: 'k1' },
    })
  })

  it('?chapter= 指定的草稿章映射到对应章序', async () => {
    api.listBookRuns.mockResolvedValue([{ id: 20 }])
    api.getBookRun.mockResolvedValue({
      chapters: [
        { chapterKey: 'k1', ordinal: 1, status: 'READY' },
        { chapterKey: 'k2', ordinal: 2, status: 'ADOPTED' },
      ],
    })
    const { redirectToStudio, replace } = harness({ chapter: '202' })

    expect(await redirectToStudio([{ id: 202, number: 2 }])).toBe(true)
    expect(replace).toHaveBeenCalledWith({
      name: 'chapterStudio',
      params: { bookId: 24, runId: 20, chapterKey: 'k2' },
    })
  })

  it('已取消任务排在活动任务之后，不优先进入作废任务', async () => {
    api.listBookRuns.mockResolvedValue([
      { id: 24, status: 'CANCELLED' },
      { id: 20, status: 'READY' },
    ])
    api.getBookRun.mockImplementation(async (_bookId: number, runId: number) =>
      runId === 24
        ? { chapters: [{ chapterKey: 'k4', ordinal: 4, status: 'ADOPTED' }] }
        : { chapters: [{ chapterKey: 'k1', ordinal: 1, status: 'READY' }] },
    )
    const { redirectToStudio, replace } = harness()

    expect(await redirectToStudio()).toBe(true)
    expect(replace).toHaveBeenCalledWith({
      name: 'chapterStudio',
      params: { bookId: 24, runId: 20, chapterKey: 'k1' },
    })
  })

  it('?wholebook=1 保持原有整书工作室跳转，不在这里处理', async () => {
    const { redirectToStudio, replace } = harness({ wholebook: '1' })

    expect(await redirectToStudio()).toBe(false)
    expect(api.listBookRuns).not.toHaveBeenCalled()
    expect(replace).not.toHaveBeenCalled()
  })

  it('接口失败时静默回退旧创作台', async () => {
    api.listBookRuns.mockRejectedValue(new Error('40400 功能未启用'))
    const { redirectToStudio, replace } = harness()

    expect(await redirectToStudio()).toBe(false)
    expect(replace).not.toHaveBeenCalled()
  })
})
