import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

/** WorkRail 依赖页面级 store 与对话轮询 API：Host provide 后挂载，mock 走真实数据流 */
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
  getRunDialogue: vi.fn(),
  postDialogueMessage: vi.fn(),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import WorkRail from '../WorkRail.vue'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'
import type { AuthorRequest, BookPlanVo, BookRunCandidate, BookRunDetail } from '@/api/wholeBook'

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

const OPTION_REQUEST = {
  id: 1, requestId: 'req-opt', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION',
  question: '主角进门的方式用哪个？', intro: '这一句影响后续两章。',
  options: [
    { id: 'window', label: '改细节：从窗翻入', description: '保留悬念，只调整这句动作。', recommended: true },
    { id: 'unlock', label: '改前章设定：门未上锁', description: '第 2 章改为虚掩。' },
  ],
  allowOther: true,
  status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
} as unknown as AuthorRequest

function runDetail(): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 2, status: 'WAITING_CONFIRMATION', trialEnabled: true, trialConfirmed: false,
      waitingReason: 'AUTHOR_QUESTION',
      actions: ['pause', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
    },
    chapters: [
      { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, continuityReady: true, targetWords: 2500, actualWords: 2400 },
      { chapterKey: 'k2', ordinal: 2, status: 'RUNNING', attempt: 1, continuityReady: false, targetWords: 2500, actualWords: 0, currentStage: 'WRITING' },
    ],
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: { authorRequest: OPTION_REQUEST, planProposal: null },
  } as unknown as BookRunDetail
}

let storeRef: WholeBookStore | null = null

async function mountRail() {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(planVo())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: 'WAITING_CONFIRMATION' }])
  api.getBookRun.mockResolvedValue(runDetail())
  api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  api.getRunChapterCandidate.mockResolvedValue(candidateVo())
  api.getRunDialogue.mockResolvedValue({
    items: [{ kind: 'AUTHOR_REQUEST', id: 'req-1', createdAt: '2026-12-17T00:00:00', request: OPTION_REQUEST }],
    pendingRequest: OPTION_REQUEST,
    pendingProposal: null,
  })
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      storeRef = store
      void store.init()
      return () => h(WorkRail)
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('WorkRail · 右栏三页签（卡点 / 对话 / 依据）', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    storeRef = null
    api.listBookPlans.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getBookReview.mockResolvedValue(null)
    api.postDialogueMessage.mockResolvedValue({})
  })

  afterEach(() => {
    Object.defineProperty(window, 'innerWidth', { value: 1024, configurable: true })
  })

  it('卡点页签：展示待决问题、章节统计与对话计数徽标，可跳到对话页签', async () => {
    const wrapper = await mountRail()

    expect(wrapper.find('[data-work-rail]').exists()).toBe(true)
    expect(wrapper.find('[data-gate-tab]').text()).toContain('主角进门的方式用哪个？')
    expect(wrapper.find('[data-rail-stats]').text()).toContain('可审')
    expect(wrapper.find('[data-pending-count]').text()).toBe('1')

    await wrapper.find('[data-gate-to-dialogue]').trigger('click')
    expect(wrapper.find('[data-dialogue-panel]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('对话页签：带选项决策卡可单选提交并携带 optionId', async () => {
    const wrapper = await mountRail()

    await wrapper.find('[data-rail-tab="dialogue"]').trigger('click')
    expect(wrapper.find('[data-option-id="window"]').text()).toContain('推荐')

    await wrapper.find('[data-option-id="window"]').trigger('click')
    api.respondAuthorRequest.mockResolvedValue({})
    await wrapper.find('[data-decision-submit]').trigger('click')
    await flushPromises()

    expect(api.respondAuthorRequest).toHaveBeenCalledWith(8, 7, 'req-opt', {
      expectedVersion: 2,
      replyType: 'ANSWER',
      text: null,
      candidateId: null,
      optionId: 'window',
    })
    wrapper.unmount()
  })

  it('宽屏 openDialogue()：直接切到对话页签', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1440, configurable: true })
    const wrapper = await mountRail()

    const rail = wrapper.findComponent(WorkRail) as unknown as {
      vm: { openDialogue?: () => void }
    }
    rail.vm.openDialogue?.()
    await flushPromises()

    expect(wrapper.find('[data-dialogue-panel]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('依据页签：无候选时显示空态，注入候选后展示审校理由', async () => {
    const wrapper = await mountRail()

    await wrapper.find('[data-rail-tab="evidence"]').trigger('click')
    expect(wrapper.find('[data-evidence-empty]').exists()).toBe(true)

    storeRef!.candidate.value = candidateVo({
      review: {
        approved: false,
        overallScore: 62,
        issues: [{ severity: 'HIGH', type: 'PACING', problem: '中段拖沓', evidence: '第 3 段重复抒情', suggestion: '压缩两段' }],
      } as never,
    })
    await flushPromises()

    expect(wrapper.find('[data-review-card]').exists()).toBe(true)
    expect(wrapper.find('[data-review-card]').text()).toContain('中段拖沓')
    wrapper.unmount()
  })
})
