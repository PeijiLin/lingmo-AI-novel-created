import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, ref } from 'vue'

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

import WorkRailIdleSummary from '../WorkRailIdleSummary.vue'
import { provideStudioShell, type StudioShellContext } from '../studioShell'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunChapter, BookRunDetail, DirectorDecision } from '@/api/wholeBook'

function planVo(): BookPlanVo {
  return {
    id: 31, bookId: 8, revision: 2, version: 3, status: 'CONFIRMED',
    intent: { synopsis: '雨夜小城', targetTotalWords: 30000, chapterCount: 3, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 3, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃[wiki:12]', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
        { chapterKey: 'k3', title: '灯影', objective: '回廊对峙', plotTurn: '信纸见水', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
  } as BookPlanVo
}

function runDetail(chapterOverrides?: Partial<Record<number, Partial<BookRunChapter>>>): BookRunDetail {
  const chapters: BookRunChapter[] = [
    { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, continuityReady: true, targetWords: 2500, actualWords: 2400 },
    { chapterKey: 'k2', ordinal: 2, status: 'RUNNING', attempt: 1, continuityReady: false, targetWords: 2500, actualWords: 600, currentStage: 'WRITING' },
    { chapterKey: 'k3', ordinal: 3, status: 'PENDING', attempt: 0, continuityReady: false, targetWords: 2500, actualWords: 0 },
  ].map((ch) => ({ ...ch, ...(chapterOverrides?.[ch.ordinal] ?? {}) }) as BookRunChapter)
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 3, status: 'RUNNING', trialEnabled: true, trialConfirmed: true,
      actions: ['pause', 'cancel'],
      policy: { executionMode: 'AUTONOMOUS', mode: 'STANDARD' },
    },
    chapters,
    totalTokens: 1200,
    usage: { usedTokens: 1200, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as unknown as BookRunDetail
}

function sampleDecisions(): DirectorDecision[] {
  return [
    {
      id: 104, round: 4, action: 'REWRITE_CHAPTER', reason: '按作者意见放慢[wiki:9]节奏',
      evidenceIds: [], status: 'DISPATCHED', createdAt: '2026-12-30T10:04:00',
    },
    {
      id: 103, round: 3, action: 'REVIEW_RANGE', reason: '检查前三章时间线',
      evidenceIds: [], status: 'APPLIED', createdAt: '2026-12-30T10:03:00',
    },
    {
      id: 102, round: 2, action: 'GENERATE_NEXT', reason: '推进薄冰场景',
      evidenceIds: [], status: 'DISPATCHED', createdAt: '2026-12-30T10:02:00',
    },
    {
      id: 101, round: 1, action: 'REFINE_CHAPTER', reason: '细化首章悬念钩子',
      evidenceIds: [], status: 'APPLIED', createdAt: '2026-12-30T10:01:00',
    },
  ]
}

interface MountedSummary {
  wrapper: ReturnType<typeof mount>
  store: WholeBookStore
  shell: StudioShellContext
}

async function mountSummary(options: {
  selectedOrdinal?: number
  chapterOverrides?: Partial<Record<number, Partial<BookRunChapter>>>
  decisions?: DirectorDecision[]
} = {}): Promise<MountedSummary> {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(planVo())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
  api.getBookRun.mockResolvedValue(runDetail(options.chapterOverrides))
  api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  api.getRunChapterCandidate.mockResolvedValue(null)
  api.listRunIssues.mockResolvedValue([])
  api.getRewriteImpact.mockResolvedValue({
    expectedVersion: 1, candidateId: 11, fromOrdinal: 1, endOrdinal: 3, laterCandidates: [],
  })

  let storeRef!: WholeBookStore
  const shell: StudioShellContext = {
    workspaceMode: ref('cockpit'),
    openCockpit: vi.fn(),
    openReader: vi.fn(),
    openBible: vi.fn(),
    openDirector: vi.fn(),
    todoOpenTick: ref(0),
    requestTodoOpen: vi.fn(),
  }

  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      provideStudioShell(shell)
      storeRef = store
      void store.init()
      return () => h(WorkRailIdleSummary)
    },
  })

  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  if (options.decisions) storeRef.decisions.value = options.decisions
  if (options.selectedOrdinal != null) storeRef.selectOrdinal(options.selectedOrdinal)
  await flushPromises()
  return { wrapper, store: storeRef, shell }
}

describe('WorkRailIdleSummary · 副驾空闲态势摘要', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getBookReview.mockResolvedValue(null)
    api.listDirectorDecisions.mockResolvedValue([])
    api.postDialogueMessage.mockResolvedValue({})
  })

  it('渲染运行脉搏卡片：任务状态、三态 SSE 连接胶囊、当前章标题与状态（剥离 wiki 标记）', async () => {
    const { wrapper, store } = await mountSummary({ selectedOrdinal: 1 })
    const root = wrapper.find('[data-todo-empty]')
    expect(root.exists()).toBe(true)
    expect(root.text()).toContain('生成中')
    expect(root.text()).toContain('轮询同步')
    expect(root.text()).toContain('铜铃')
    expect(root.text()).not.toContain('[wiki:12]')
    expect(root.text()).toContain('待采用')

    store.streamState.value = 'connected'
    await flushPromises()
    expect(root.text()).toContain('实时流已连接')

    store.streamState.value = 'reconnecting'
    await flushPromises()
    expect(root.text()).toContain('重连中…')

    store.streamState.value = 'fallback'
    await flushPromises()
    expect(root.text()).toContain('轮询同步')
    wrapper.unmount()
  })

  it('渲染 2×2 快捷操作并联动扫描、重写、设定集与导演抽屉', async () => {
    const { wrapper, store, shell } = await mountSummary({ selectedOrdinal: 1 })
    const scanSpy = vi.spyOn(store, 'scanIssues')
    const rewriteSpy = vi.spyOn(store, 'openRewrite')

    await wrapper.find('[data-scan-issues]').trigger('click')
    await flushPromises()
    expect(scanSpy).toHaveBeenCalledTimes(1)

    await wrapper.find('[data-idle-rewrite]').trigger('click')
    await flushPromises()
    expect(rewriteSpy).toHaveBeenCalledTimes(1)
    expect(rewriteSpy.mock.calls[0]?.[0].ordinal).toBe(1)

    await wrapper.find('[data-idle-bible]').trigger('click')
    expect(shell.openBible).toHaveBeenCalledTimes(1)
    expect(wrapper.findComponent(WorkRailIdleSummary).emitted('open-bible')).toHaveLength(1)

    await wrapper.find('[data-idle-director]').trigger('click')
    expect(shell.openDirector).toHaveBeenCalledTimes(1)
    expect(wrapper.findComponent(WorkRailIdleSummary).emitted('open-director')).toHaveLength(1)
    wrapper.unmount()
  })

  it('展示最新 3 条导演决策并支持打开导演抽屉', async () => {
    const { wrapper, shell } = await mountSummary({ selectedOrdinal: 1, decisions: sampleDecisions() })
    const text = wrapper.text()
    expect(text).toContain('第 4 拍')
    expect(text).toContain('定向重写')
    expect(text).toContain('按作者意见放慢节奏')
    expect(text).not.toContain('[wiki:9]')
    expect(text).toContain('第 3 拍')
    expect(text).toContain('范围检查')
    expect(text).toContain('第 2 拍')
    expect(text).toContain('生成下一章')
    expect(text).not.toContain('第 1 拍')

    await wrapper.find('[data-idle-all-decisions]').trigger('click')
    expect(shell.openDirector).toHaveBeenCalledTimes(1)
    expect(wrapper.findComponent(WorkRailIdleSummary).emitted('open-director')).toHaveLength(1)
    wrapper.unmount()
  })

  it.each(['READY', 'ADOPTED', 'NEEDS_ATTENTION'] as const)(
    'Review Focus #4：章节为 %s 时快捷重写条调用 openRewrite 并清空输入，绝不调 postDialogueMessage',
    async (status) => {
      const { wrapper, store } = await mountSummary({
        selectedOrdinal: 1,
        chapterOverrides: { 1: { status } },
      })
      const rewriteSpy = vi.spyOn(store, 'openRewrite')
      const input = wrapper.find('[data-idle-rewrite-input]')
      const submit = wrapper.find('[data-idle-rewrite-submit]')
      expect(input.exists()).toBe(true)
      expect(submit.exists()).toBe(true)

      await input.setValue('   ')
      expect(submit.attributes('disabled')).toBeDefined()
      expect(api.postDialogueMessage).not.toHaveBeenCalled()
      expect(rewriteSpy).not.toHaveBeenCalled()

      await input.setValue('节奏放慢一些')
      expect(submit.attributes('disabled')).toBeUndefined()
      await submit.trigger('click')
      await flushPromises()

      expect(rewriteSpy).toHaveBeenCalledTimes(1)
      expect(rewriteSpy.mock.calls[0]?.[0].ordinal).toBe(1)
      expect(rewriteSpy.mock.calls[0]?.[1]).toBe('节奏放慢一些')
      expect((input.element as HTMLInputElement).value).toBe('')
      expect(api.postDialogueMessage).not.toHaveBeenCalled()
      wrapper.unmount()
    },
  )

  it.each(['RUNNING', 'PENDING', 'CHECKING_CONTINUITY'] as const)(
    'Review Focus #4：章节为 %s 时显示只读提示、隐藏/禁用提交且绝不调 postDialogueMessage',
    async (status) => {
      const { wrapper } = await mountSummary({
        selectedOrdinal: 2,
        chapterOverrides: { 2: { status } },
      })
      expect(wrapper.text()).toContain('导演需要裁定时此处会自动弹出决策卡与对话输入')
      const submit = wrapper.find('[data-idle-rewrite-submit]')
      expect(!submit.exists() || submit.attributes('disabled') !== undefined).toBe(true)
      expect(wrapper.find('[data-idle-rewrite]').attributes('disabled')).toBeDefined()
      expect(api.postDialogueMessage).not.toHaveBeenCalled()
      wrapper.unmount()
    },
  )

  it('快捷重写条展示当前章号，且 getRewriteImpact 失败时保留用户输入不清空', async () => {
    const { wrapper } = await mountSummary({
      selectedOrdinal: 1,
      chapterOverrides: { 1: { status: 'READY' } },
    })
    api.getRewriteImpact.mockRejectedValueOnce(new Error('评估超时'))
    expect(wrapper.find('[data-idle-rewrite-bar]').text()).toContain('第 1 章')

    const input = wrapper.find('[data-idle-rewrite-input]')
    expect(input.attributes('placeholder')).toContain('第 1 章')
    await input.setValue('保留悬念不要点破')
    await wrapper.find('[data-idle-rewrite-submit]').trigger('click')
    await flushPromises()

    expect((input.element as HTMLInputElement).value).toBe('保留悬念不要点破')
    wrapper.unmount()
  })
})
