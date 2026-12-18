import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

/** RunBoard 依赖页面级 store：Host provide 后挂载，api mock 走真实数据流 */
const api = vi.hoisted(() => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  getBookPlan: vi.fn(),
  createBookPlan: vi.fn(),
  editBookPlan: vi.fn(),
  confirmBookPlan: vi.fn(),
  extendBookPlan: vi.fn(),
  refineBookVolume: vi.fn(),
  createBookRun: vi.fn(),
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
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import RunBoard from '../../components/wholebook/RunBoard.vue'
import { provideWholeBook } from '../../composables/useWholeBookStore'
import type { BookRunDetail } from '@/api/wholeBook'

function runDetail(status: string, extra: Record<string, unknown> = {}): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 2, version: 1,
      startOrdinal: 1, endOrdinal: 3, status, trialEnabled: true, trialConfirmed: false,
      actions: status === 'WAITING_CONFIRMATION' ? ['pause', 'cancel'] : ['pause', 'resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters: [
      { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, continuityReady: true, targetWords: 2500, actualWords: 2400 },
      { chapterKey: 'k2', ordinal: 2, status: 'RUNNING', attempt: 1, continuityReady: false, targetWords: 2500, actualWords: 0, currentStage: 'WRITING' },
    ],
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

async function mountBoard(initialRun: BookRunDetail | null) {
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      if (initialRun) {
        // 预置任务状态，跳过 restore（模拟已有任务的工作台）
        api.listBookRuns.mockResolvedValue([{ id: initialRun.run.id, status: initialRun.run.status }])
        api.getBookRun.mockResolvedValue(initialRun)
        api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
      }
      void store.init()
      return () => h(RunBoard)
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('RunBoard · 整书任务看板（重构版）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  })

  it('无任务时渲染启动表单；提交时携带执行模式与试写开关', async () => {
    // 预置已确认规划：启动任务依赖 confirmedPlan（无规划时启动入口不可用）
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue({
      id: 31, revision: 1, version: 2, status: 'CONFIRMED',
      intent: { synopsis: '雨夜小城', targetTotalWords: 30000, chapterCount: 3 },
      content: { chapters: [] }, validationIssues: [],
      continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    } as never)
    api.listBookRuns.mockResolvedValue([])
    const wrapper = await mountBoard(null)

    const start = wrapper.find('[data-run-start]')
    expect(start.exists()).toBe(true)
    expect(wrapper.find('[data-create-run]').exists()).toBe(true)

    api.createBookRun.mockResolvedValue({ id: 9, status: 'QUEUED' })
    api.getBookRun.mockResolvedValue(runDetail('QUEUED'))
    await wrapper.find('[data-create-run]').trigger('click')
    await flushPromises()

    expect(api.createBookRun).toHaveBeenCalledWith(8, expect.objectContaining({
      trialEnabled: true,
      executionMode: 'WORKFLOW',
    }))
    wrapper.unmount()
  })

  it('运行中：展示状态头/进度/当前动作，可用操作按 actions 驱动', async () => {
    const wrapper = await mountBoard(runDetail('RUNNING'))

    expect(wrapper.find('[data-run-header]').text()).toContain('生成中')
    expect(wrapper.find('[data-run-progress-count]').text()).toContain('规划 2 章')
    expect(wrapper.find('[data-run-pause]').exists()).toBe(true)
    // READY 章出现勾选，RUNNING 章展示当前阶段
    expect(wrapper.find('[data-adopt-check="1"]').exists()).toBe(true)
    expect(wrapper.find('[data-run-chapter-ordinal="2"]').find('[data-chapter-stage]').text()).toContain('写作中')
    wrapper.unmount()
  })

  it('试写确认（WAITING_CONFIRMATION+TRIAL）：确认继续/缩减末章', async () => {
    // getBookRun 保持返回 WAITING_CONFIRMATION：两个操作各自验证调用参数
    const wrapper = await mountBoard(runDetail('WAITING_CONFIRMATION', { waitingReason: 'TRIAL' }))

    expect(wrapper.find('[data-trial-confirm]').exists()).toBe(true)
    api.resumeBookRun.mockResolvedValue({ id: 7, status: 'RUNNING' })

    await wrapper.find('[data-trial-end]').setValue('4')
    await wrapper.find('[data-trial-confirm-scope]').trigger('click')
    await flushPromises()
    expect(api.resumeBookRun).toHaveBeenCalledWith(8, 7, 1, 4)

    await wrapper.find('[data-trial-confirm-all]').trigger('click')
    await flushPromises()
    expect(api.resumeBookRun).toHaveBeenCalledWith(8, 7, 1, undefined)
    wrapper.unmount()
  })

  it('待处理作者问询：提交答复携带期望版本', async () => {
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'AUTHOR_QUESTION' })
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-1', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION', question: '主角的名字用哪个？',
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    }
    const wrapper = await mountBoard(detail)

    expect(wrapper.find('[data-pending-request]').text()).toContain('主角的名字用哪个？')
    await wrapper.find('[data-author-answer]').setValue('用林川')
    api.respondAuthorRequest.mockResolvedValue({})
    await wrapper.find('[data-author-answer-submit]').trigger('click')
    await flushPromises()

    expect(api.respondAuthorRequest).toHaveBeenCalledWith(8, 7, 'req-1', {
      expectedVersion: 2,
      replyType: 'ANSWER',
      text: '用林川',
      candidateId: null,
      optionId: null,
    })
    wrapper.unmount()
  })

  it('勾选可采用章后批量采用：候选并行拉取 + 提交选择', async () => {
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'TRIAL' })
    const wrapper = await mountBoard(detail)

    await wrapper.find('[data-adopt-check="1"]').setValue(true)
    expect(wrapper.find('[data-adopt-run]').exists()).toBe(true)

    api.getRunChapterCandidate.mockResolvedValue({ id: 11, draftId: 51, expectedContentRevision: 1 })
    api.adoptBookRun.mockResolvedValue({ chapters: [{ ordinal: 1 }], conflicts: [] })
    api.getBookRun.mockResolvedValue(runDetail('RUNNING'))
    await wrapper.find('[data-adopt-run]').trigger('click')
    await flushPromises()

    expect(api.getRunChapterCandidate).toHaveBeenCalledWith(8, 7, 'k1')
    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 7, 1, [
      expect.objectContaining({ chapterKey: 'k1', candidateId: 11, draftId: 51 }),
    ])
    wrapper.unmount()
  })

  it('阻断章提示与取消二次确认（未确认不调接口）', async () => {
    const detail = runDetail('RUNNING', { actions: ['pause', 'cancel'] })
    detail.chapters = [
      { chapterKey: 'k1', ordinal: 1, status: 'RUNNING', attempt: 1, continuityReady: false, targetWords: 2500, actualWords: 0 },
    ]
    const wrapper = await mountBoard(detail)

    expect(wrapper.find('[data-adoption-blocked]').text()).toContain('第 1 章尚未就绪')

    expect(api.cancelBookRun).not.toHaveBeenCalled()
    await wrapper.find('[data-run-cancel]').trigger('click')
    expect(api.cancelBookRun).not.toHaveBeenCalled()
    expect(wrapper.find('[data-cancel-dialog]').exists()).toBe(true)
    wrapper.unmount()
  })
})
