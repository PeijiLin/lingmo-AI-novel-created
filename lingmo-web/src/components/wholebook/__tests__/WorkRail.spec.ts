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
  listRunIssues: vi.fn(),
  getBookReview: vi.fn(),
  getCreationCapabilities: vi.fn(),
  listDirectorDecisions: vi.fn(),
  listExecutionCards: vi.fn(),
  getRunDialogue: vi.fn(),
  postDialogueMessage: vi.fn(),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/api/wholeBookStream', () => ({
  streamBookRun: vi.fn(() => new Promise(() => {})),
}))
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

async function mountRail(railProps: { drawer?: boolean; collapsible?: boolean } = {}) {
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
      return () => h(WorkRail, railProps)
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('WorkRail · 决策轨（待办 / 对话 / 依据）', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    storeRef = null
    Object.defineProperty(window, 'innerWidth', { value: 1440, configurable: true })
    api.listBookPlans.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getBookReview.mockResolvedValue(null)
    api.listDirectorDecisions.mockResolvedValue([])
    api.postDialogueMessage.mockResolvedValue({})
    api.respondAuthorRequest.mockResolvedValue({})
  })

  afterEach(() => {
    Object.defineProperty(window, 'innerWidth', { value: 1024, configurable: true })
  })

  it('默认落「待办」页签：决策卡直接办理（选项单选提交携带 optionId），不再有重复统计与跳转路牌', async () => {
    const wrapper = await mountRail()

    expect(wrapper.find('[data-work-rail]').exists()).toBe(true)
    expect(wrapper.find('[data-rail-tab="todo"]').text()).toContain('待办')
    expect(wrapper.find('[data-pending-count]').text()).toBe('1')

    const todo = wrapper.find('[data-todo-tab]')
    expect(todo.text()).toContain('主角进门的方式用哪个？')
    expect(todo.find('[data-option-id="window"]').text()).toContain('推荐')

    // 旧的卡点页签统计与「去对话里选择」跳转已移除
    expect(wrapper.find('[data-rail-stats]').exists()).toBe(false)
    expect(wrapper.find('[data-gate-to-dialogue]').exists()).toBe(false)

    await todo.find('[data-option-id="window"]').trigger('click')
    await todo.find('[data-decision-submit]').trigger('click')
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

  it('对话页签：时间线 + 决策卡仍可单选提交', async () => {
    api.getRunDialogue.mockResolvedValue({
      items: [{ kind: 'AUTHOR_REQUEST', id: 'req-1', createdAt: '2026-12-17T00:00:00', request: OPTION_REQUEST }],
      pendingRequest: null,
      pendingProposal: null,
    })
    const wrapper = await mountRail()
    // 服务端时间线尚未带上待处理卡时，待办页签以 pending 为准仍能直接办理
    expect(wrapper.find('[data-todo-tab] [data-pending-request]').exists()).toBe(true)

    await wrapper.find('[data-rail-tab="dialogue"]').trigger('click')
    expect(wrapper.find('[data-dialogue-panel]').exists()).toBe(true)
    await wrapper.find('[data-option-id="window"]').trigger('click')
    await wrapper.find('[data-decision-submit]').trigger('click')
    await flushPromises()
    expect(api.respondAuthorRequest).toHaveBeenCalledWith(8, 7, 'req-opt', expect.objectContaining({ optionId: 'window' }))
    wrapper.unmount()
  })

  it('宽屏 openDialogue()：从对话页签切回「待办」页签', async () => {
    const wrapper = await mountRail()
    await wrapper.find('[data-rail-tab="dialogue"]').trigger('click')
    expect(wrapper.find('[data-dialogue-panel]').exists()).toBe(true)

    const rail = wrapper.findComponent(WorkRail) as unknown as { vm: { openDialogue?: () => void } }
    rail.vm.openDialogue?.()
    await flushPromises()

    expect(wrapper.find('[data-todo-tab]').exists()).toBe(true)
    expect(wrapper.find('[data-rail-tab="todo"]').attributes('aria-selected')).toBe('true')
    expect(wrapper.find('[data-rail-tab="dialogue"]').attributes('aria-selected')).toBe('false')
    wrapper.unmount()
  })

  it('中宽屏（1024–1279）openDialogue()：切到待办并发 open-drawer 事件', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1100, configurable: true })
    const wrapper = await mountRail()
    const rail = wrapper.findComponent(WorkRail) as unknown as { vm: { openDialogue?: () => void } }
    rail.vm.openDialogue?.()
    await flushPromises()

    expect(wrapper.find('[data-todo-tab]').exists()).toBe(true)
    expect(wrapper.findComponent(WorkRail).emitted('open-drawer')).toBeTruthy()
    wrapper.unmount()
  })

  it('窄屏（<1024）：浮动待办胶囊出现，点击打开底部 Sheet，并在对话上方渲染冲突处理面板', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 600, configurable: true })
    const wrapper = await mountRail()

    storeRef!.run.value!.chapters[0].pendingContinuityCount = 1
    storeRef!.candidate.value = candidateVo({
      continuity: {
        status: 'BLOCKED',
        report: {
          checks: [{ checkId: 'chk-n1', kind: 'TIMELINE', description: '窄屏时间线冲突', verdict: 'BLOCKED', reason: '午夜钟声' }],
        },
      },
    })
    await flushPromises()

    const trigger = document.body.querySelector('[data-rail-sheet-trigger]') as HTMLButtonElement | null
    expect(trigger).not.toBeNull()
    expect(trigger?.textContent).toContain('待办 2')
    trigger?.click()
    await flushPromises()
    expect(document.body.textContent).toContain('待办与对话')

    const sheetConflicts = document.body.querySelector('[data-sheet-conflicts]')
    expect(sheetConflicts).not.toBeNull()
    expect(sheetConflicts?.textContent).toContain('窄屏时间线冲突')
    const dialogueEl = sheetConflicts!.parentElement!.querySelector('[data-dialogue-panel]')
    expect(dialogueEl).not.toBeNull()
    expect(sheetConflicts!.compareDocumentPosition(dialogueEl!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()

    const locateBtn = sheetConflicts!.querySelector('[data-b1-locate]') as HTMLButtonElement
    locateBtn.click()
    await flushPromises()
    expect(wrapper.findComponent(WorkRail).emitted('locate-evidence')).toEqual([['午夜钟声']])
    expect(document.body.querySelector('[data-sheet-conflicts]')).toBeNull()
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

    // 若候选属于第 1 章但当前选中第 2 章，不得残留渲染第 1 章审校理由
    storeRef!.openOrdinal.value = 1
    storeRef!.selectedOrdinal.value = 2
    await flushPromises()
    expect(wrapper.find('[data-review-card]').exists()).toBe(false)
    expect(wrapper.find('[data-evidence-empty]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('待办 N 包含连续性待裁定数但不计入 Critic HIGH 提醒；空态仅在决策与 B1/B2/C 均空时显示', async () => {
    const wrapper = await mountRail()

    // 1 条决策卡 + 2 项连续性阻断 = 3；Critic HIGH 不计入 N
    storeRef!.run.value!.chapters[0].pendingContinuityCount = 2
    storeRef!.candidate.value = candidateVo({
      review: {
        approved: false,
        issues: [{ severity: 'HIGH', type: 'PACING', problem: '开篇偏慢', evidence: '第 1 段铺陈过长', suggestion: '提前入戏' }],
      } as never,
    })
    await flushPromises()
    expect(wrapper.find('[data-pending-count]').text()).toBe('3')

    // 清除决策卡与连续性待裁定，仅剩 B2 高优提醒：待办徽标归零不显示，但因 B2 存在仍不显示空态
    storeRef!.run.value!.pending = null
    storeRef!.run.value!.chapters[0].pendingContinuityCount = 0
    api.getRunDialogue.mockResolvedValue({ items: [], pendingRequest: null, pendingProposal: null })
    const rail = wrapper.findComponent(WorkRail) as unknown as { vm: { openTodo?: () => void } }
    rail.vm.openTodo?.()
    await flushPromises()
    expect(wrapper.find('[data-pending-count]').exists()).toBe(false)
    expect(wrapper.find('[data-todo-empty]').exists()).toBe(false)
    expect(wrapper.find('[data-conflict-b2]').exists()).toBe(true)

    // 转发 locate-evidence 与 jump-chapter 事件
    await wrapper.find('[data-b2-locate]').trigger('click')
    expect(wrapper.findComponent(WorkRail).emitted('locate-evidence')).toEqual([['第 1 段铺陈过长']])

    storeRef!.pendingChecks.value = [{
      chapterOrdinal: 2,
      chapterKey: 'k2',
      candidateId: 21,
      candidateRevision: 1,
      checkId: 'chk-2',
      kind: 'TIMELINE',
      description: '时间倒流',
      verdict: 'BLOCKED',
    }]
    await flushPromises()
    await wrapper.find('[data-jump-chapter="2"]').trigger('click')
    expect(wrapper.findComponent(WorkRail).emitted('jump-chapter')).toEqual([[2]])
    wrapper.unmount()
  })

  it('SSE 已连接时暂停对话轮询，收到 dialogueRefreshTick 变化立即刷新一次', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = await mountRail()
      expect(api.getRunDialogue).toHaveBeenCalledTimes(1)

      storeRef!.streamState.value = 'connected'
      await flushPromises()
      await vi.advanceTimersByTimeAsync(6500)
      expect(api.getRunDialogue).toHaveBeenCalledTimes(1)

      storeRef!.dialogueRefreshTick.value += 1
      await flushPromises()
      expect(api.getRunDialogue).toHaveBeenCalledTimes(2)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('collapsible 为 true 且非 drawer 时渲染收起按钮并发出 collapse 事件', async () => {
    const wrapper = await mountRail({ collapsible: true, drawer: false })
    const btn = wrapper.find('[data-rail-collapse]')
    expect(btn.exists()).toBe(true)
    expect(btn.attributes('aria-label')).toBe('收起副驾')
    expect(wrapper.find('[data-rail-close]').exists()).toBe(false)

    await btn.trigger('click')
    expect(wrapper.findComponent(WorkRail).emitted('collapse')).toHaveLength(1)
    wrapper.unmount()
  })

  it('存在任务且 decisions 为空时挂载后懒加载一次导演决策，失败静默不弹窗', async () => {
    const { toast } = await import('@/composables/useToast')
    api.listDirectorDecisions.mockRejectedValue(new Error('network down'))

    const wrapper = await mountRail()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(1)
    expect(api.listDirectorDecisions).toHaveBeenCalledWith(8, 7, 50)
    expect(toast.error).not.toHaveBeenCalled()
    expect(toast.warning).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('切换任务 A → B → A 时清空旧任务决策并重新调用 listDirectorDecisions 拉取', async () => {
    const decisionA = {
      id: 1, round: 1, action: 'GENERATE_NEXT', reason: '任务 A 决策',
      evidenceIds: [], status: 'DISPATCHED', createdAt: '2026-12-30T10:00:00',
    }
    const decisionB = {
      id: 2, round: 1, action: 'REVIEW_RANGE', reason: '任务 B 决策',
      evidenceIds: [], status: 'APPLIED', createdAt: '2026-12-30T10:05:00',
    }
    api.listDirectorDecisions.mockImplementation(async (_bookId: number, runId: number) => {
      if (runId === 7) return [decisionA]
      if (runId === 9) return [decisionB]
      return []
    })

    const wrapper = await mountRail()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(1)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 7, 50)
    expect(storeRef!.decisions.value).toEqual([decisionA])

    // 切到任务 B（9）：即使 decisions 非空（属任务 A），也必须重新拉取 B
    storeRef!.run.value = { ...runDetail(), run: { ...runDetail().run, id: 9 } }
    await flushPromises()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(2)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 9, 50)
    expect(storeRef!.decisions.value).toEqual([decisionB])

    // 切回任务 A（7）：不能沿用 B 的决策或因曾加载过 A 而跳过
    storeRef!.run.value = runDetail()
    await flushPromises()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(3)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 7, 50)
    expect(storeRef!.decisions.value).toEqual([decisionA])

    // A -> null -> B：中途置空后切到新任务也不残留旧决策
    storeRef!.run.value = null
    await flushPromises()
    expect(storeRef!.decisions.value).toEqual([])
    storeRef!.run.value = { ...runDetail(), run: { ...runDetail().run, id: 9 } }
    await flushPromises()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(4)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 9, 50)
    expect(storeRef!.decisions.value).toEqual([decisionB])
    wrapper.unmount()
  })

  it('listDirectorDecisions 首次失败后，切出再切回该任务会重试拉取且静默不 toast', async () => {
    const { toast } = await import('@/composables/useToast')
    const decisionA = {
      id: 1, round: 2, action: 'FINISH', reason: '重试成功',
      evidenceIds: [], status: 'FINISH_VERIFIED', createdAt: '2026-12-30T10:10:00',
    }
    let aAttempts = 0
    api.listDirectorDecisions.mockImplementation(async (_bookId: number, runId: number) => {
      if (runId === 7) {
        aAttempts += 1
        if (aAttempts === 1) throw new Error('transient error')
        return [decisionA]
      }
      return []
    })

    const wrapper = await mountRail()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(1)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 7, 50)
    expect(storeRef!.decisions.value).toEqual([])
    expect(toast.error).not.toHaveBeenCalled()
    expect(toast.warning).not.toHaveBeenCalled()

    // 切到任务 9
    storeRef!.run.value = { ...runDetail(), run: { ...runDetail().run, id: 9 } }
    await flushPromises()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(2)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 9, 50)

    // 切回任务 7：重试并成功写入决策
    storeRef!.run.value = runDetail()
    await flushPromises()
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(3)
    expect(api.listDirectorDecisions).toHaveBeenLastCalledWith(8, 7, 50)
    expect(storeRef!.decisions.value).toEqual([decisionA])
    expect(toast.error).not.toHaveBeenCalled()
    expect(toast.warning).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})