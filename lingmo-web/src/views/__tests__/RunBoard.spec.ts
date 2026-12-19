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
  // 与真实实现对齐：信封 code 40400 = 整书功能未启用
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import RunBoard from '../../components/wholebook/RunBoard.vue'
import { provideWholeBook } from '../../composables/useWholeBookStore'
import type { BookPlanVo, BookRunCandidate, BookRunDetail } from '@/api/wholeBook'

function planVo(): BookPlanVo {
  return {
    id: 31, bookId: 8, revision: 2, version: 3, status: 'CONFIRMED',
    intent: { synopsis: '雨夜小城', targetTotalWords: 30000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
  } as BookPlanVo
}

function candidateVo(overrides: Partial<BookRunCandidate> = {}): BookRunCandidate {
  return {
    id: 11, revision: 1, text: '雾港的夜从铜铃声里醒来。', snapshotId: 1, fingerprint: 'fp-1',
    draftId: 51, expectedContentRevision: 1,
    ...overrides,
  } as BookRunCandidate
}

function runDetail(status: string, extra: Record<string, unknown> = {}): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 2, status, trialEnabled: true, trialConfirmed: false,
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

function primePlan() {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(planVo())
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
        api.getRunChapterCandidate.mockResolvedValue(candidateVo())
      }
      void store.init()
      return () => h(RunBoard)
    },
  })
  const wrapper = mount(Host, {
    attachTo: document.body,
    global: {
      stubs: {
        RouterLink: { template: '<a><slot /></a>' },
        Teleport: true,
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('RunBoard · 右栏任务看板', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    api.getBookReview.mockResolvedValue(null)
    api.getRunChapterCandidate.mockResolvedValue(candidateVo())
  })

  it('无任务时渲染启动表单；提交时携带执行模式与试写开关', async () => {
    primePlan()
    api.listBookRuns.mockResolvedValue([])
    const wrapper = await mountBoard(null)

    expect(wrapper.find('[data-run-start]').exists()).toBe(true)
    expect(wrapper.find('[data-create-run]').exists()).toBe(true)
    expect(wrapper.find('[data-run-header]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-workbench]').exists()).toBe(false)

    api.createBookRun.mockResolvedValue({ id: 9, status: 'QUEUED' })
    api.getBookRun.mockResolvedValue(runDetail('QUEUED'))
    await wrapper.find('[data-create-run]').trigger('click')
    await flushPromises()

    expect(api.createBookRun).toHaveBeenCalledWith(8, expect.objectContaining({
      planId: 31,
      trialEnabled: true,
      executionMode: 'WORKFLOW',
      mode: 'STANDARD',
    }))
    wrapper.unmount()
  })

  it('运行中：展示 sticky 任务条/进度与当前章工作台，默认落在待采用章', async () => {
    primePlan()
    const wrapper = await mountBoard(runDetail('RUNNING'))

    expect(wrapper.find('[data-run-header]').text()).toContain('生成中')
    expect(wrapper.find('[data-run-progress-count]').text()).toContain('已采用 0 / 2')
    expect(wrapper.find('[data-run-pause]').exists()).toBe(true)
    // 左栏卷脊由 StudioWorkspace 承载；RunBoard 只负责右栏：默认优先级落在待采用章（第 1 章）
    expect(wrapper.find('[data-run-pane]').exists()).toBe(false)
    expect(wrapper.find('[data-spine-chapter="1"]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-title]').text()).toBe('铜铃')
    expect(wrapper.find('[data-action-adopt]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('试写确认（WAITING_CONFIRMATION+TRIAL）：确认继续/缩减末章', async () => {
    primePlan()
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
    primePlan()
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'AUTHOR_QUESTION' })
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-1', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION', question: '主角的名字用哪个？',
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    } as never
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

  it('当前章采用 AI 稿：拉取候选绑定信息后提交单章采用', async () => {
    primePlan()
    const wrapper = await mountBoard(runDetail('WAITING_CONFIRMATION', { waitingReason: 'TRIAL' }))

    expect(wrapper.find('[data-action-adopt]').exists()).toBe(true)
    api.getRunChapterCandidate.mockResolvedValue(candidateVo())
    api.adoptBookRun.mockResolvedValue({ chapters: [{ ordinal: 1 }], conflicts: [] })
    api.getBookRun.mockResolvedValue(runDetail('RUNNING'))
    await wrapper.find('[data-action-adopt]').trigger('click')
    await flushPromises()

    expect(api.getRunChapterCandidate).toHaveBeenCalledWith(8, 7, 'k1')
    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 7, 1, [
      expect.objectContaining({
        chapterKey: 'k1',
        candidateId: 11,
        candidateRevision: 1,
        draftId: 51,
        expectedContentRevision: 1,
      }),
    ])
    wrapper.unmount()
  })

  it('阻断章提示与取消二次确认（未确认不调接口）', async () => {
    primePlan()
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
