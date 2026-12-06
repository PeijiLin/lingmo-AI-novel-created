import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  getBookRun: vi.fn(),
  listAuthorRequests: vi.fn(),
  listBookRuns: vi.fn(),
  listDirectorDecisions: vi.fn(),
  listExecutionCards: vi.fn(),
  listPlanProposals: vi.fn(),
  respondAuthorRequest: vi.fn(),
  resolvePlanProposal: vi.fn(),
}))
vi.mock('@/api/wholeBook', () => api)

import { useBookDirector } from '../useBookDirector'

function summary(overrides: Record<string, unknown> = {}) {
  return {
    id: 31,
    bookId: 8,
    planId: 12,
    planVersion: 3,
    version: 4,
    startOrdinal: 1,
    endOrdinal: 3,
    status: 'READY',
    trialEnabled: true,
    trialConfirmed: true,
    actions: [],
    ...overrides,
  }
}

function detail(runOverrides: Record<string, unknown> = {}, pending: unknown = null) {
  return {
    run: summary(runOverrides),
    chapters: [],
    totalTokens: 0,
    usage: { usedTokens: 0, reservedTokens: 0, uncertainTokens: 0 },
    pending,
  }
}

const QUESTION_PENDING = {
  authorRequest: {
    id: 1,
    requestId: 'r1',
    runId: 31,
    originRole: 'DIRECTOR',
    requestType: 'QUESTION',
    question: '继续吗？',
    status: 'PENDING',
    version: 2,
    createdAt: '',
  },
  planProposal: null,
}

describe('useBookDirector · A6 导演工作区', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    api.listBookRuns.mockResolvedValue([summary()])
    api.getBookRun.mockResolvedValue(detail())
    api.listDirectorDecisions.mockResolvedValue([])
    api.listAuthorRequests.mockResolvedValue([])
    api.listPlanProposals.mockResolvedValue([])
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('定位最近任务并并行加载账本', async () => {
    const director = useBookDirector(8)

    expect(await director.load()).toBe(true)
    expect(api.getBookRun).toHaveBeenCalledWith(8, 31)
    expect(api.listDirectorDecisions).toHaveBeenCalledWith(8, 31)
    expect(api.listAuthorRequests).toHaveBeenCalledWith(8, 31)
    expect(api.listPlanProposals).toHaveBeenCalledWith(8, 31)
    expect(director.run.value?.run.id).toBe(31)
  })

  it('无任务时保持空态', async () => {
    api.listBookRuns.mockResolvedValue([])
    const director = useBookDirector(8)

    expect(await director.load()).toBe(false)
    expect(director.run.value).toBeNull()
  })

  it('答复携带期望版本、候选并刷新', async () => {
    api.getBookRun.mockResolvedValue(detail({ status: 'WAITING_CONFIRMATION' }, QUESTION_PENDING))
    api.respondAuthorRequest.mockResolvedValue({})
    const director = useBookDirector(8)
    await director.load()

    await director.respond('ANSWER', '继续')

    expect(api.respondAuthorRequest).toHaveBeenCalledWith(8, 31, 'r1', {
      expectedVersion: 2,
      replyType: 'ANSWER',
      text: '继续',
      candidateId: null,
    })
    expect(api.getBookRun).toHaveBeenCalledTimes(2)
  })

  it('提案裁定透传接受/拒绝', async () => {
    api.getBookRun.mockResolvedValue(detail({ status: 'WAITING_CONFIRMATION' }, {
      authorRequest: null,
      planProposal: {
        id: 2,
        proposalId: 'p1',
        runId: 31,
        basePlanId: 12,
        basePlanVersion: 3,
        diff: '{}',
        reason: '扩章',
        status: 'PENDING',
        version: 1,
        createdAt: '',
      },
    }))
    api.resolvePlanProposal.mockResolvedValue({})
    const director = useBookDirector(8)
    await director.load()

    await director.resolve(true, '同意')

    expect(api.resolvePlanProposal).toHaveBeenCalledWith(8, 31, 'p1', {
      expectedVersion: 1,
      accept: true,
      note: '同意',
    })
  })

  it('章卡版本按章加载', async () => {
    api.listExecutionCards.mockResolvedValue([{ revision: 1, card: '{}' }])
    const director = useBookDirector(8)
    await director.load()

    await director.loadCards('k1')

    expect(api.listExecutionCards).toHaveBeenCalledWith(8, 31, 'k1')
    expect(director.cards.value).toHaveLength(1)
  })
})
