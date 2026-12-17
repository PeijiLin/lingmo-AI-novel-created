import { flushPromises, mount } from '@vue/test-utils'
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

const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import DirectorConsole from '../DirectorConsole.vue'

function summary(overrides: Record<string, unknown> = {}) {
  return {
    id: 31,
    bookId: 8,
    planId: 12,
    planVersion: 3,
    version: 4,
    startOrdinal: 1,
    endOrdinal: 3,
    status: 'WAITING_CONFIRMATION',
    trialEnabled: true,
    trialConfirmed: true,
    actions: [],
    ...overrides,
  }
}

function detail(pending: unknown, runOverrides: Record<string, unknown> = {}) {
  return {
    run: summary(runOverrides),
    chapters: [{ chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, continuityReady: true, targetWords: 1600, actualWords: 1500 }],
    totalTokens: 0,
    usage: { usedTokens: 0, reservedTokens: 0, uncertainTokens: 0 },
    pending,
  }
}

const QUESTION = {
  id: 1,
  requestId: 'r1',
  runId: 31,
  originRole: 'DIRECTOR',
  requestType: 'QUESTION',
  question: '主角是否保留该线索？',
  status: 'PENDING',
  version: 2,
  candidateId: null,
  createdAt: '',
}

const PROPOSAL = {
  id: 2,
  proposalId: 'p1',
  runId: 31,
  basePlanId: 12,
  basePlanVersion: 3,
  diff: '{"chapters":[]}',
  reason: '扩展一章收束伏笔',
  impact: '{"fromOrdinal":1}',
  status: 'PENDING',
  version: 1,
  createdAt: '',
}

async function mountConsole(extraProps: Record<string, unknown> = {}) {
  const wrapper = mount(DirectorConsole, { props: { bookId: 8, ...extraProps } })
  await flushPromises()
  return wrapper
}

describe('DirectorConsole · A6 导演工作区', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    api.listBookRuns.mockResolvedValue([summary()])
    api.getBookRun.mockResolvedValue(detail(null))
    api.listDirectorDecisions.mockResolvedValue([])
    api.listAuthorRequests.mockResolvedValue([])
    api.listPlanProposals.mockResolvedValue([])
    api.respondAuthorRequest.mockResolvedValue({})
    api.resolvePlanProposal.mockResolvedValue({})
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('无任务时提示先去启动整书任务', async () => {
    api.listBookRuns.mockResolvedValue([])
    const wrapper = await mountConsole()

    expect(wrapper.text()).toContain('尚无整书任务')
    wrapper.unmount()
  })

  it('加载失败展示 InkError 而非「尚无整书任务」空态，重试成功恢复', async () => {
    api.listBookRuns.mockRejectedValueOnce(new Error('导演账本暂不可用'))
    const wrapper = await mountConsole()

    expect(wrapper.find('[data-ink-error]').exists()).toBe(true)
    expect(wrapper.text()).toContain('导演账本加载失败')
    expect(wrapper.text()).not.toContain('尚无整书任务')

    api.listBookRuns.mockResolvedValue([])
    await wrapper.find('[data-ink-error] button').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-ink-error]').exists()).toBe(false)
    expect(wrapper.text()).toContain('尚无整书任务')
    wrapper.unmount()
  })

  it('问询卡点可填写并提交答复', async () => {
    api.getBookRun.mockResolvedValue(detail({ authorRequest: QUESTION, planProposal: null }))
    const wrapper = await mountConsole()

    expect(wrapper.find('[data-pending-request]').text()).toContain('主角是否保留该线索？')
    await wrapper.find('[data-author-answer]').setValue('保留，下一章回收')
    await wrapper.find('[data-author-answer-submit]').trigger('click')
    await flushPromises()

    expect(api.respondAuthorRequest).toHaveBeenCalledWith(8, 31, 'r1', expect.objectContaining({
      expectedVersion: 2,
      replyType: 'ANSWER',
      text: '保留，下一章回收',
    }))
    wrapper.unmount()
  })

  it('规划提案展示差异并可接受', async () => {
    api.getBookRun.mockResolvedValue(detail({ authorRequest: null, planProposal: PROPOSAL }))
    const wrapper = await mountConsole()

    expect(wrapper.find('[data-pending-proposal]').text()).toContain('扩展一章收束伏笔')
    expect(wrapper.find('[data-proposal-diff]').text()).toContain('"chapters"')
    await wrapper.find('[data-proposal-accept]').trigger('click')
    await flushPromises()

    expect(api.resolvePlanProposal).toHaveBeenCalledWith(8, 31, 'p1', expect.objectContaining({
      expectedVersion: 1,
      accept: true,
    }))
    wrapper.unmount()
  })

  it('决策时间线展示动作与理由', async () => {
    api.listDirectorDecisions.mockResolvedValue([{
      id: 9,
      round: 2,
      action: 'REFINE_CHAPTER',
      reason: '收紧本章冲突',
      evidenceIds: [],
      status: 'APPLIED',
      createdAt: '2026-12-06T08:00:00Z',
    }])
    const wrapper = await mountConsole()

    expect(wrapper.text()).toContain('第 2 拍')
    expect(wrapper.text()).toContain('细化章卡')
    expect(wrapper.text()).toContain('收紧本章冲突')
    wrapper.unmount()
  })

  it('通知深链的卡点已失效时明确提示而非静默（终审 Important-3）', async () => {
    api.getBookRun.mockResolvedValue(detail({ authorRequest: QUESTION, planProposal: null }))
    const wrapper = await mountConsole({ focusRequestId: 'stale-request-id' })

    expect(toast.warning).toHaveBeenCalledWith(
      expect.stringContaining('已处理或已失效'),
      expect.anything(),
    )
    wrapper.unmount()
  })

  it('通知深链命中当前卡点时不误报失效', async () => {
    api.getBookRun.mockResolvedValue(detail({ authorRequest: QUESTION, planProposal: null }))
    const wrapper = await mountConsole({ focusRequestId: 'r1' })

    expect(toast.warning).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
