import { flushPromises, mount } from '@vue/test-utils'
import { nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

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
  adoptionConflicts: vi.fn(() => null),
  getRunChapterCandidate: vi.fn(),
  retryRunChapter: vi.fn(),
  getRewriteImpact: vi.fn(),
  respondAuthorRequest: vi.fn(),
  resolvePlanProposal: vi.fn(),
  resolveContinuityIssue: vi.fn(),
  resolveContinuityIssues: vi.fn(),
  createBookReview: vi.fn(),
  getBookReview: vi.fn(),
  getCreationCapabilities: vi.fn(),
  listDirectorDecisions: vi.fn(),
  listExecutionCards: vi.fn(),
  getRunDialogue: vi.fn(() => Promise.resolve({ items: [], pendingRequest: null, pendingProposal: null })),
  postDialogueMessage: vi.fn(() => Promise.resolve({})),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() }),
}))

import StudioWorkspace from '../StudioWorkspace.vue'
import WorkRail from '../WorkRail.vue'
import { provideStudioShell, type StudioShellContext, type StudioWorkspaceMode } from '../studioShell'
import { provideWholeBook } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunCandidate, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

const ORIGINAL_INNER_WIDTH = window.innerWidth

function setInnerWidth(value: number) {
  Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value })
}

function plan(overrides: Partial<BookPlanVo> = {}): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 3,
    version: 4,
    status: 'CONFIRMED',
    intent: { synopsis: '长夜更夫。雾港的夜从铜铃声里醒来。', targetTotalWords: 30000, chapterCount: 3, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 3, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
        { chapterKey: 'k3', title: '灯下故人', objective: '认出故人', plotTurn: '故人问铃', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...overrides,
  } as BookPlanVo
}

function oldPlan(): BookPlanVo {
  return plan({
    id: 30,
    revision: 2,
    version: 3,
    intent: { synopsis: '长夜更夫。', targetTotalWords: 20000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      mainPlot: '旧版主线',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
      ],
    },
  })
}

function chapter(ordinal: number, status: BookRunChapter['status'], extra: Partial<BookRunChapter> = {}): BookRunChapter {
  return {
    chapterKey: `k${ordinal}`,
    ordinal,
    status,
    attempt: 1,
    candidateId: status === 'READY' || status === 'NEEDS_ATTENTION' ? ordinal * 10 + 1 : undefined,
    continuityReady: status === 'READY' || status === 'ADOPTED',
    targetWords: 2500,
    actualWords: status === 'READY' ? 2400 : 0,
    ...extra,
  } as BookRunChapter
}

function runDetail(
  chapters: BookRunChapter[],
  extra: Record<string, unknown> = {},
): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 4, version: 1,
      startOrdinal: chapters[0]?.ordinal ?? 1,
      endOrdinal: chapters[chapters.length - 1]?.ordinal ?? 1,
      status: 'PAUSED', trialEnabled: false, trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters,
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

function candidateVo(id: number): BookRunCandidate {
  return {
    id, revision: 1, text: `第 ${id} 号候选正文。`, snapshotId: 1, fingerprint: `fp-${id}`,
    draftId: 50 + id, expectedContentRevision: 1,
  } as BookRunCandidate
}

function primeApi() {
  api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
  api.getBookReview.mockResolvedValue(null)
  api.getRunActivity.mockResolvedValue({
    current: {},
    progress: { adopted: 0, ready: 1, running: 0, pending: 2, total: 3 },
    events: [],
  })
  api.getRunChapterCandidate.mockImplementation((_bookId: number, _runId: number, chapterKey: string) => {
    const ordinal = Number(chapterKey.replace('k', '')) || 1
    return Promise.resolve(candidateVo(ordinal * 10 + 1))
  })
}

interface Mounted {
  wrapper: ReturnType<typeof mount>
  store: ReturnType<typeof provideWholeBook>
  shell: StudioShellContext | null
  historyEvents: { count: number }
  locateEvents: { count: number }
}

async function mountWorkspace(options: {
  narrow?: boolean
  defaultMode?: StudioWorkspaceMode
  withShell?: boolean
  shellMode?: StudioWorkspaceMode
} = {}): Promise<Mounted> {
  if (options.narrow) setInnerWidth(600)
  const historyEvents = { count: 0 }
  let store!: ReturnType<typeof provideWholeBook>
  let shell: StudioShellContext | null = null
  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      if (options.withShell) {
        const workspaceMode = ref<StudioWorkspaceMode>(options.shellMode ?? 'cockpit')
        const todoOpenTick = ref(0)
        shell = provideStudioShell({
          workspaceMode,
          openCockpit: () => { workspaceMode.value = 'cockpit' },
          openReader: () => { workspaceMode.value = 'reader' },
          openBible: vi.fn(),
          openDirector: vi.fn(),
          todoOpenTick,
          requestTodoOpen: () => { todoOpenTick.value += 1 },
        })
      }
      void store.init()
      return () => h(StudioWorkspace, {
        bookName: '长夜更夫',
        ...(options.defaultMode ? { defaultMode: options.defaultMode } : {}),
        onHistory: () => { historyEvents.count += 1 },
      })
    },
  })
  const wrapper = mount(Host, {
    attachTo: document.body,
    global: {
      stubs: {
        RouterLink: { template: '<a><slot /></a>' },
      },
    },
  })
  await flushPromises()
  await nextTick()
  await flushPromises()
  return { wrapper, store, shell, historyEvents, locateEvents: { count: 0 } }
}

describe('StudioWorkspace · 整书创作左右工作台', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    for (const value of Object.values(api)) {
      if (typeof value === 'function' && 'mockReset' in value) {
        (value as ReturnType<typeof vi.fn>).mockReset()
      }
    }
    localStorage.clear()
    document.body.innerHTML = ''
    setInnerWidth(ORIGINAL_INNER_WIDTH)
    window.history.replaceState({}, '')
    primeApi()
  })

  afterEach(() => {
    setInnerWidth(ORIGINAL_INNER_WIDTH)
    window.history.replaceState({}, '')
  })

  it('批量采用：全选可采用章节后连续采用，提交各章候选绑定', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'READY'), chapter(2, 'READY'), chapter(3, 'PENDING')]))
    api.adoptBookRun.mockResolvedValue({ chapters: [{ ordinal: 1 }, { ordinal: 2 }], conflicts: [] })

    const { wrapper, store } = await mountWorkspace({ defaultMode: 'reader' })
    expect(wrapper.find('[data-batch-adopt]').exists()).toBe(true)
    await wrapper.find('[data-batch-select-all]').trigger('click')
    expect(store.selectedOrdinals.value).toEqual([1, 2])

    await wrapper.find('[data-batch-adopt-run]').trigger('click')
    await flushPromises()
    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 7, 1, [
      expect.objectContaining({ chapterKey: 'k1', candidateId: 11, candidateRevision: 1, draftId: 61, expectedContentRevision: 1 }),
      expect.objectContaining({ chapterKey: 'k2', candidateId: 21, candidateRevision: 1, draftId: 71, expectedContentRevision: 1 }),
    ])
    wrapper.unmount()
  })

  it('桌面左右布局 + 旧版规划：左栏用任务版规划，横幅只在右栏顶部且查看新版不自动切换', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockImplementation((_bookId: number, planId: number) => (
      Promise.resolve(planId === 31 ? plan() : oldPlan())
    ))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    const detail = runDetail(
      [chapter(1, 'READY'), chapter(2, 'READY')],
      { planId: 30, planVersion: 3, startOrdinal: 1, endOrdinal: 2 },
    )
    api.getBookRun.mockResolvedValue(detail)

    const { wrapper, store, historyEvents } = await mountWorkspace({ defaultMode: 'reader' })

    // 根容器为纵向 flex：任务胶囊条在上，三栏网格在下
    const root = wrapper.find('[data-studio-workspace]')
    expect(root.classes()).toContain('flex')
    expect(root.classes()).toContain('flex-col')
    expect(wrapper.find('[data-studio-workspace] [data-run-strip]').exists()).toBe(true)
    const grid = wrapper.find('[data-studio-grid]')
    expect(grid.classes()).toContain('lg:grid-cols-[280px_minmax(0,1fr)]')
    expect(grid.classes()).toContain('min-[1280px]:grid-cols-[280px_minmax(0,1fr)_360px]')
    expect(grid.classes()).toContain('xl:grid-cols-[300px_minmax(0,1fr)_340px]')
    expect(grid.classes()).toContain('2xl:grid-cols-[320px_minmax(0,1fr)_368px]')
    expect(wrapper.find('[data-work-rail-pane]').exists()).toBe(true)
    const spinePane = wrapper.find('[data-spine-pane]')
    const runPane = wrapper.find('[data-run-pane]')
    expect(spinePane.classes()).toContain('overflow-y-auto')
    // 中栏不再整栏滚动：稿纸独立滚动容器（章头 sticky 在滚动区内），状态区不侵入阅读流
    expect(runPane.classes()).toContain('overflow-hidden')
    const scroll = runPane.find('[data-run-scroll]')
    expect(scroll.exists()).toBe(true)
    expect(scroll.classes()).toContain('overflow-y-auto')
    expect(runPane.html()).toContain('max-w-[760px]')
    expect(runPane.find('[data-run-live]').exists()).toBe(true)

    // 旧版横幅只在右栏顶部（role=status），文案含版本与新增章节
    const banner = runPane.find('[data-old-plan-banner]')
    expect(spinePane.find('[data-old-plan-banner]').exists()).toBe(false)
    expect(banner.exists()).toBe(true)
    expect(banner.attributes('role')).toBe('status')
    const bannerText = banner.text().replace(/\s+/g, '')
    expect(bannerText).toContain('本任务基于旧确认版（规划第2版）')
    expect(bannerText).toContain('当前规划已更新到第3版')
    expect(bannerText).toContain('新版新增1章（第3章）')
    expect(bannerText).toContain('本任务仍按第2版执行，不会自动切换。')

    // 左栏徽标读任务版规划，章节来自旧版（仅 2 章），不混入当前新版第 3 章
    expect(spinePane.find('[data-plan-version-badge]').text()).toContain('任务基于 · 第 2 版')
    expect(spinePane.find('[data-spine-chapter="1"]').exists()).toBe(true)
    expect(spinePane.find('[data-spine-chapter="2"]').exists()).toBe(true)
    expect(spinePane.find('[data-spine-chapter="3"]').exists()).toBe(false)
    expect(api.getBookPlan).toHaveBeenCalledWith(8, 30)

    // 查看新版：打开版本历史，不切换当前规划（plan 保持 31）
    await banner.find('[data-old-plan-history]').trigger('click')
    await flushPromises()
    expect(historyEvents.count).toBe(1)
    expect(store.plan.value?.id).toBe(31)
    expect(store.runPlan.value?.id).toBe(30)
    wrapper.unmount()
  })

  it('嵌入鉴权失败：中栏顶部常驻警告横幅（服务端 ragWarning 下发）', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    const detail = runDetail([chapter(1, 'READY'), chapter(2, 'PENDING')])
    ;(detail as unknown as Record<string, unknown>).ragWarning = {
      code: 'EMBEDDING_AUTH',
      message: '知识库嵌入服务鉴权失败（401），RAG 检索与回灌已暂停；正文生成不受影响，请联系管理员更新 Embedding API Key。',
      at: '2026-12-20T10:00:00',
    }
    api.getBookRun.mockResolvedValue(detail)

    const { wrapper } = await mountWorkspace({ defaultMode: 'reader' })
    const runPane = wrapper.find('[data-run-pane]')
    const banner = runPane.find('[data-rag-warning]')
    expect(banner.exists()).toBe(true)
    expect(banner.attributes('role')).toBe('status')
    expect(banner.text()).toContain('RAG 检索与回灌已暂停')
    wrapper.unmount()
  })

  it('选中章失效兜底：role=status 提示并定位，重新选章后提示消失', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'READY'), chapter(2, 'PENDING'), chapter(3, 'PENDING')]))

    const { wrapper, store } = await mountWorkspace({ defaultMode: 'reader' })
    expect(store.selectedOrdinal.value).toBe(1)
    expect(store.selectOrdinal(3)).toBe(true)
    await nextTick()

    // 任务范围缩窄到仅第 1 章：第 3 章变为范围外，回落默认优先级并提示
    store.run.value = runDetail([chapter(1, 'READY')], { startOrdinal: 1, endOrdinal: 1 })
    store.syncSelection()
    await nextTick()
    expect(store.selectedOrdinal.value).toBe(1)
    const notice = wrapper.find('[data-selection-notice]')
    expect(notice.exists()).toBe(true)
    expect(notice.attributes('role')).toBe('status')
    expect(notice.text()).toContain('所选章不在本次任务范围，已定位到第 1 章')
    expect(wrapper.find('[data-spine-chapter="3"]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-spine-chapter="1"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-selection-notice]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('任务条卡点计数可点击：定位到首个卡点章、焦点移到章标题，右栏显示卡点 alert', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY'),
      chapter(2, 'NEEDS_ATTENTION', { candidateId: null, failureReason: '连续性检查未通过：旧名册冲突' }),
      chapter(3, 'PENDING'),
    ]))

    const { wrapper } = await mountWorkspace({ defaultMode: 'reader' })

    // 默认优先级：卡点章（第 2 章）先暴露
    expect(wrapper.find('[data-chapter-title]').text()).toBe('薄冰')
    const alert = wrapper.find('[data-chapter-workbench] [data-blocked-alert]')
    expect(alert.exists()).toBe(true)
    expect(alert.attributes('role')).toBe('alert')
    expect(alert.text()).toContain('第 2 章「薄冰」卡点待处理')
    expect(alert.text()).toContain('连续性检查未通过：旧名册冲突')

    // 切换到第 1 章后，点任务条卡点计数一键定位回第 2 章并聚焦标题
    await wrapper.find('[data-spine-chapter="1"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-chapter-title]').text()).toBe('铜铃')

    const blockedButton = wrapper.find('[data-run-blocked-count]')
    expect(blockedButton.exists()).toBe(true)
    expect(blockedButton.attributes('aria-label')).toBe('有 1 个卡点待处理，定位到第 2 章')
    await blockedButton.trigger('click')
    await flushPromises()
    await nextTick()

    expect(wrapper.find('[data-chapter-title]').text()).toBe('薄冰')
    expect(wrapper.find('[data-spine-chapter="2"]').attributes('aria-current')).toBe('true')
    expect(document.activeElement).toBe(wrapper.find('[data-chapter-title]').element)
    wrapper.unmount()
  })

  it('窄屏（<1024px）：章目 ↔ 详情 分屏切换，详情顶部「← 卷章」返回，浏览器返回先回章目', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'READY'), chapter(2, 'PENDING'), chapter(3, 'PENDING')]))

    const { wrapper } = await mountWorkspace({ narrow: true, defaultMode: 'reader' })
    const root = wrapper.find('[data-studio-workspace]')
    expect(root.attributes('data-narrow')).toBe('true')
    expect(root.attributes('data-mobile-view')).toBe('list')
    expect(wrapper.find('[data-spine-pane]').attributes('style') ?? '').not.toContain('display: none')
    expect(wrapper.find('[data-run-pane]').attributes('style')).toContain('display: none')

    // 章目点击某章 → 进入详情，焦点移到章标题
    await wrapper.find('[data-spine-chapter="2"]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(root.attributes('data-mobile-view')).toBe('detail')
    expect(wrapper.find('[data-spine-pane]').attributes('style')).toContain('display: none')
    expect(wrapper.find('[data-run-pane]').attributes('style') ?? '').not.toContain('display: none')
    const back = wrapper.find('[data-mobile-detail-bar] [data-mobile-back]')
    expect(back.text()).toContain('←')
    expect(back.text()).toContain('卷章')
    expect(wrapper.find('[data-chapter-title]').text()).toBe('薄冰')
    expect(document.activeElement).toBe(wrapper.find('[data-chapter-title]').element)
    expect(window.history.state?.lingmoStudioDetail).toBe(true)

    // 浏览器返回：先回章目，不直接离开页面
    window.dispatchEvent(new PopStateEvent('popstate'))
    await nextTick()
    expect(root.attributes('data-mobile-view')).toBe('list')
    expect(wrapper.find('[data-spine-pane]').attributes('style') ?? '').not.toContain('display: none')
    expect(wrapper.find('[data-run-pane]').attributes('style')).toContain('display: none')

    // 详情顶部「卷章」按钮同样可返回章目
    await wrapper.find('[data-spine-chapter="2"]').trigger('click')
    await flushPromises()
    await nextTick()
    await wrapper.find('[data-mobile-back]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(root.attributes('data-mobile-view')).toBe('list')
    wrapper.unmount()
  })

  it('无任务：右栏收起为两栏，中栏只保留开卷卡，左栏待写章目可选中但不改动表单', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([])

    const { wrapper, store } = await mountWorkspace()

    expect(wrapper.find('[data-spine-pane] [data-run-start]').exists()).toBe(false)
    expect(wrapper.find('[data-run-pane] [data-run-start]').exists()).toBe(true)
    // 无任务态：没有待办 / 对话可承载，右栏整体收起，网格只保留左栏 + 中栏
    expect(wrapper.find('[data-work-rail-pane]').exists()).toBe(false)
    const grid = wrapper.find('[data-studio-grid]')
    expect(grid.classes()).toContain('xl:grid-cols-[300px_minmax(0,1fr)]')
    expect(grid.classes()).not.toContain('min-[1280px]:grid-cols-[280px_minmax(0,1fr)_360px]')
    // 开卷卡：执行模式选项卡 + 试写选项保留原交互与数据属性
    expect(wrapper.find('[data-run-start]').findAll('input[type="radio"]').length).toBeGreaterThanOrEqual(2)
    expect(wrapper.find('[data-trial-enabled]').exists()).toBe(true)
    expect(wrapper.find('[data-run-pane] [data-run-header]').exists()).toBe(false)
    expect(wrapper.find('[data-run-pane] [data-chapter-workbench]').exists()).toBe(false)
    expect(wrapper.find('[data-spine-chapter="2"]').text()).toContain('待写')

    const modeBefore = (wrapper.find('[data-execution-mode-workflow]').element as HTMLInputElement).checked
    await wrapper.find('[data-spine-chapter="2"]').trigger('click')
    await flushPromises()
    expect(store.selectedOrdinal.value).toBe(2)
    expect(wrapper.find('[data-spine-chapter="2"]').attributes('aria-current')).toBe('true')
    expect((wrapper.find('[data-execution-mode-workflow]').element as HTMLInputElement).checked).toBe(modeBefore)
    expect(wrapper.find('[data-run-pane] [data-run-start]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('专注阅读：章头「专注」收起任务条与左右栏，浮动坞可翻章，Esc 退出且选中章不丢', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'READY'), chapter(2, 'PENDING'), chapter(3, 'PENDING')]))

    const { wrapper, store } = await mountWorkspace({ defaultMode: 'reader' })
    const root = wrapper.find('[data-studio-workspace]')
    expect(root.attributes('data-focus')).toBeUndefined()

    // 进入专注：隐藏左右栏与任务条，中栏单列
    await wrapper.find('[data-focus-toggle]').trigger('click')
    await nextTick()
    expect(root.attributes('data-focus')).toBe('true')
    expect(wrapper.find('[data-spine-pane]').attributes('style')).toContain('display: none')
    expect(wrapper.find('[data-work-rail-pane]').classes()).toContain('hidden')
    // 任务胶囊条（RunTaskStrip 根节点）v-show 隐藏
    expect(wrapper.find('[data-focus-hidden]').attributes('style')).toContain('display: none')
    expect(wrapper.find('[data-studio-grid]').classes()).toContain('grid-cols-1')
    // 浮动坞出现，可翻章
    expect(wrapper.find('[data-focus-dock]').exists()).toBe(true)
    await wrapper.find('[data-focus-next]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(store.selectedOrdinal.value).toBe(2)
    expect(wrapper.find('[data-chapter-title]').text()).toBe('薄冰')

    // Esc 退出：恢复三栏，选中章保持第 2 章
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(root.attributes('data-focus')).toBeUndefined()
    expect(wrapper.find('[data-spine-pane]').attributes('style') ?? '').not.toContain('display: none')
    expect(store.selectedOrdinal.value).toBe(2)
    wrapper.unmount()
  })

  it('中宽屏（1024–1279）：右栏收为边缘把手，点击展开待办抽屉，关闭按钮收起', async () => {
    setInnerWidth(1180)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    const detail = runDetail([chapter(1, 'READY'), chapter(2, 'PENDING')])
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-mid', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION',
        question: '主角的名字用哪个？', status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    } as never
    api.getBookRun.mockResolvedValue(detail)

    const { wrapper } = await mountWorkspace({ defaultMode: 'reader' })
    const root = wrapper.find('[data-studio-workspace]')
    expect(root.attributes('data-narrow')).toBeUndefined()

    const handle = wrapper.find('[data-rail-handle]')
    expect(handle.exists()).toBe(true)
    expect(handle.text()).toContain('待办 1')

    // 点击把手：右栏变为固定覆盖层抽屉，显示可直接办理的待办决策卡
    await handle.trigger('click')
    await flushPromises()
    const railPane = wrapper.find('[data-work-rail-pane]')
    expect(railPane.classes()).toContain('fixed')
    expect(railPane.classes()).toContain('w-[340px]')
    expect(wrapper.find('[data-rail-scrim]').exists()).toBe(true)
    expect(wrapper.find('[data-todo-tab]').text()).toContain('主角的名字用哪个？')

    // 关闭按钮收起抽屉，把手恢复
    await wrapper.find('[data-rail-close]').trigger('click')
    await nextTick()
    expect(wrapper.find('[data-rail-scrim]').exists()).toBe(false)
    expect(wrapper.find('[data-rail-handle]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('根级 RewriteDialog、证据定位桥接与卡点直达待办抽屉', async () => {
    setInnerWidth(1180)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'NEEDS_ATTENTION', { candidateId: 11, continuityReady: false, failureReason: '旧信时间冲突' }),
      chapter(2, 'READY', { candidateId: 21 }),
    ]))
    api.getRunChapterCandidate.mockImplementation((_bookId: number, _runId: number, chapterKey: string) => {
      if (chapterKey === 'k1') {
        return Promise.resolve({
          id: 11,
          revision: 1,
          draftId: 61,
          expectedContentRevision: 1,
          text: '开篇雾色很浓。\n\n门缝里塞进一封雨夜密信。\n\n尾声归于沉寂。',
          snapshotId: 1,
          fingerprint: 'fp-11',
          continuity: {
            status: 'BLOCKED',
            report: {
              summary: '1 项阻断',
              checks: [
                { checkId: 'chk-1', kind: 'TIMELINE', description: '信件时间冲突', verdict: 'BLOCKED', reason: '雨夜密信' },
              ],
            },
          },
        } as BookRunCandidate)
      }
      return Promise.resolve(candidateVo(21))
    })
    api.getRewriteImpact.mockResolvedValue({
      expectedVersion: 1,
      candidateId: 11,
      fromOrdinal: 1,
      endOrdinal: 2,
      laterCandidates: [21],
      evidence: [],
      conservative: true,
    })

    const { wrapper, store } = await mountWorkspace({ defaultMode: 'reader' })

    // 1. RunBoard 底部不再挂载 PendingChecksCard / RewriteDialog
    expect(wrapper.find('[data-pending-checks]').exists()).toBe(false)
    expect(document.body.querySelector('[data-rewrite-dialog]')).toBeNull()

    // 2. AttentionBar 「去处理」选中阻断章并打开中宽屏待办抽屉
    await wrapper.find('[data-attention-locate]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(store.selectedOrdinal.value).toBe(1)
    expect(wrapper.find('[data-rail-scrim]').exists()).toBe(true)
    expect(wrapper.find('[data-rail-tab="todo"]').attributes('aria-selected')).toBe('true')

    // 3. WorkRail 「定位正文」桥接到 ChapterWorkbench 段落高亮，且中宽屏抽屉自动收起避免遮挡
    await wrapper.find('[data-b1-locate]').trigger('click')
    await flushPromises()
    await nextTick()
    const highlighted = wrapper.find('[data-candidate-text] [data-paragraph-index="1"]')
    expect(highlighted.attributes('data-evidence-highlighted')).toBe('true')
    expect(wrapper.find('[data-rail-scrim]').exists()).toBe(false)

    // 4. 重新展开抽屉，根级 RewriteDialog 由待办冲突卡触发打开，且打开时按 Escape 不应连带关闭抽屉
    await wrapper.find('[data-rail-handle]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-rail-scrim]').exists()).toBe(true)
    await wrapper.find('[data-b1-rewrite]').trigger('click')
    await flushPromises()
    expect(document.body.querySelector('[data-rewrite-dialog]')).not.toBeNull()
    expect(store.rewrite.chapterKey).toBe('k1')
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(wrapper.find('[data-rail-scrim]').exists()).toBe(true)
    store.cancelRewrite()
    await flushPromises()

    // 5. WorkRail 「跳转第 N 章」桥接到 onLocateOrdinal
    store.pendingChecks.value = [{
      chapterOrdinal: 2,
      chapterKey: 'k2',
      candidateId: 21,
      candidateRevision: 1,
      checkId: 'chk-2',
      kind: 'PROP',
      description: '旧铃线索',
      verdict: 'BLOCKED',
    }]
    await flushPromises()
    await wrapper.find('[data-jump-chapter="2"]').trigger('click')
    await flushPromises()
    expect(store.selectedOrdinal.value).toBe(2)

    wrapper.unmount()
  })

  it('宽屏（>=1280px）可拖拽分栏分隔线与键盘调节 + 全景进度表视图切换联动', async () => {
    setInnerWidth(1440)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, continuityReady: true, highReviewIssueCount: 0 }),
      chapter(2, 'NEEDS_ATTENTION', { candidateId: 21, continuityReady: false, pendingContinuityCount: 1 }),
      chapter(3, 'PENDING'),
    ]))

    const { wrapper } = await mountWorkspace({ defaultMode: 'reader' })

    // 1. 竖向分隔线可访问且支持键盘调整和双击重置
    const leftSplitter = wrapper.find('[data-splitter="left"]')
    const rightSplitter = wrapper.find('[data-splitter="right"]')
    expect(leftSplitter.attributes('role')).toBe('separator')
    expect(leftSplitter.attributes('aria-orientation')).toBe('vertical')
    expect(rightSplitter.attributes('role')).toBe('separator')
    expect(rightSplitter.attributes('aria-orientation')).toBe('vertical')

    await leftSplitter.trigger('keydown', { key: 'ArrowRight' })
    await nextTick()
    expect(leftSplitter.attributes('aria-valuenow')).toBe('308')
    expect(JSON.parse(localStorage.getItem('lingmo:studio-panes') || '{}')).toEqual({ left: 308, right: 368 })

    await leftSplitter.trigger('dblclick')
    await nextTick()
    expect(leftSplitter.attributes('aria-valuenow')).toBe('292')

    await rightSplitter.trigger('keydown', { key: 'ArrowLeft' })
    await nextTick()
    expect(rightSplitter.attributes('aria-valuenow')).toBe('384')

    await rightSplitter.trigger('dblclick')
    await nextTick()
    expect(rightSplitter.attributes('aria-valuenow')).toBe('368')

    // 2. RunBoard 已不再内置冗余的全景进度表切换栏
    expect(wrapper.find('[data-run-view-switch]').exists()).toBe(false)
    expect(wrapper.find('[data-run-matrix-pane]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('双模式切换：默认全景驾驶舱隐藏左栏，下钻审阅与返回全景不卸载副驾实例', async () => {
    setInnerWidth(1440)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, continuityReady: true }),
      chapter(2, 'PENDING'),
      chapter(3, 'PENDING'),
    ]))

    const { wrapper, store } = await mountWorkspace()

    // 默认 cockpit 模式：展示驾驶舱、隐藏左栏与左侧分隔线、保持右栏挂载
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(true)
    expect(wrapper.find('[data-spine-pane]').attributes('style')).toContain('display: none')
    expect(wrapper.find('[data-splitter="left"]').exists()).toBe(false)
    expect(wrapper.find('[data-splitter="right"]').exists()).toBe(true)
    expect(wrapper.find('[data-work-rail-pane]').exists()).toBe(true)
    const railBefore = wrapper.findComponent(WorkRail).element
    const railUidBefore = wrapper.findComponent(WorkRail).vm.$.uid

    // 点击卡片进入阅读审阅：左栏与 ChapterWorkbench 出现，同一 WorkRail 实例不卸载
    await wrapper.find('[data-card-inspect="1"]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(false)
    expect(wrapper.find('[data-spine-pane]').attributes('style') ?? '').not.toContain('display: none')
    expect(wrapper.find('[data-chapter-workbench]').exists()).toBe(true)
    expect(store.selectedOrdinal.value).toBe(1)
    expect(wrapper.findComponent(WorkRail).element).toBe(railBefore)
    expect(wrapper.findComponent(WorkRail).vm.$.uid).toBe(railUidBefore)

    // 点击左栏顶部「← 返回全景驾驶舱」回到 cockpit
    const backCockpit = wrapper.find('[data-spine-back-cockpit]')
    expect(backCockpit.exists()).toBe(true)
    await backCockpit.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(true)
    expect(wrapper.find('[data-spine-pane]').attributes('style')).toContain('display: none')
    expect(wrapper.findComponent(WorkRail).element).toBe(railBefore)
    expect(wrapper.findComponent(WorkRail).vm.$.uid).toBe(railUidBefore)

    wrapper.unmount()
  })

  it('窄屏驾驶舱：展示待办/对话按钮确保底部 Sheet 可达', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'READY'), chapter(2, 'PENDING')]))

    const { wrapper } = await mountWorkspace({ narrow: true })
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(true)
    expect(wrapper.find('[data-mobile-rail-trigger]').exists()).toBe(true)
    expect(wrapper.find('[data-mobile-detail-bar]').exists()).toBe(false)

    await wrapper.find('[data-mobile-rail-trigger]').trigger('click')
    await flushPromises()
    expect(document.body.textContent).toContain('待办与对话')

    wrapper.unmount()
  })

  it('桌面端副驾折叠与自动展开：冲突处理与 todoOpenTick 自动展开并切至待办页签', async () => {
    setInnerWidth(1440)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, continuityReady: true }),
      chapter(2, 'NEEDS_ATTENTION', { candidateId: 21, continuityReady: false, pendingContinuityCount: 1 }),
      chapter(3, 'PENDING'),
    ]))

    const { wrapper, store, shell } = await mountWorkspace({ withShell: true, shellMode: 'cockpit' })

    // 1. 桌面端点击副驾收起按钮：隐藏右栏、持久化 localStorage、显示右边缘把手
    const collapseBtn = wrapper.find('[data-rail-collapse]')
    expect(collapseBtn.exists()).toBe(true)
    await collapseBtn.trigger('click')
    await nextTick()
    expect(wrapper.find('[data-work-rail-pane]').classes()).toContain('hidden')
    expect(wrapper.find('[data-work-rail-pane]').attributes('style')).toContain('display: none')
    expect(localStorage.getItem('lingmo:studio-rail-collapsed')).toBe('1')
    expect(wrapper.find('[data-rail-handle]').exists()).toBe(true)
    expect(wrapper.find('[data-strip-rail-toggle]').exists()).toBe(true)

    // 先切到依据页签以便验证自动展开会切回待办页签
    wrapper.findComponent(WorkRail).vm.openEvidence()
    await nextTick()

    // 2. 点击驾驶舱卡片「处理冲突」：自动展开副驾并切到待办页签、选中冲突章
    await wrapper.find('[data-card-conflict="2"]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(localStorage.getItem('lingmo:studio-rail-collapsed')).toBe('0')
    expect(wrapper.find('[data-work-rail-pane]').classes()).not.toContain('hidden')
    expect(wrapper.find('[data-rail-handle]').exists()).toBe(false)
    expect(store.selectedOrdinal.value).toBe(2)
    expect(wrapper.find('[data-rail-tab="todo"]').attributes('aria-selected')).toBe('true')

    // 3. 再次收起副驾并递增 shell.todoOpenTick：同样自动展开并切回待办
    await wrapper.find('[data-strip-rail-toggle]').trigger('click')
    await nextTick()
    expect(localStorage.getItem('lingmo:studio-rail-collapsed')).toBe('1')
    wrapper.findComponent(WorkRail).vm.openEvidence()
    await nextTick()

    shell!.requestTodoOpen()
    await flushPromises()
    await nextTick()
    expect(localStorage.getItem('lingmo:studio-rail-collapsed')).toBe('0')
    expect(wrapper.find('[data-work-rail-pane]').classes()).not.toContain('hidden')
    expect(wrapper.find('[data-rail-tab="todo"]').attributes('aria-selected')).toBe('true')

    wrapper.unmount()
  })

  it('驾驶舱内定位原句证据：自动切至阅读审阅模式并高亮目标段落', async () => {
    setInnerWidth(1440)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'NEEDS_ATTENTION', { candidateId: 11, continuityReady: false, pendingContinuityCount: 1 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11,
      revision: 1,
      draftId: 61,
      expectedContentRevision: 1,
      text: '开篇雾色很浓。\n\n门缝里塞进一封雨夜密信。\n\n尾声归于沉寂。',
      snapshotId: 1,
      fingerprint: 'fp-11',
      continuity: {
        status: 'BLOCKED',
        report: {
          summary: '1 项阻断',
          checks: [
            { checkId: 'chk-1', kind: 'TIMELINE', description: '信件时间冲突', verdict: 'BLOCKED', reason: '雨夜密信' },
          ],
        },
      },
    } as BookRunCandidate)

    const { wrapper } = await mountWorkspace({ withShell: true, shellMode: 'cockpit' })
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(true)

    wrapper.findComponent(WorkRail).vm.$emit('locate-evidence', '雨夜密信')
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-workbench]').exists()).toBe(true)
    const highlighted = wrapper.find('[data-candidate-text] [data-paragraph-index="1"]')
    expect(highlighted.attributes('data-evidence-highlighted')).toBe('true')

    wrapper.unmount()
  })

  it('驾驶舱内 RunTaskStrip 卡点徽章与无候选 NEEDS_ATTENTION 卡片均下钻阅读台展示重试告警', async () => {
    setInnerWidth(1440)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, continuityReady: true }),
      chapter(2, 'NEEDS_ATTENTION', { candidateId: null, pendingContinuityCount: 0, failureReason: '生成中断' }),
      chapter(3, 'PENDING'),
    ]))

    const { wrapper, shell } = await mountWorkspace({ withShell: true, shellMode: 'cockpit' })
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(true)

    // 1. RunTaskStrip @select-chapter（卡点徽章）切至阅读台并显示阻断告警
    await wrapper.find('[data-run-blocked-count]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-workbench] [data-blocked-alert]').text()).toContain('生成中断')

    // 2. 返回驾驶舱，无候选且无连续性待裁定卡片点「处理冲突」同样下钻阅读台
    shell!.openCockpit()
    await flushPromises()
    await nextTick()
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(true)
    await wrapper.find('[data-card-conflict="2"]').trigger('click')
    await flushPromises()
    await nextTick()
    expect(wrapper.find('[data-wholebook-cockpit]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-workbench] [data-blocked-alert]').text()).toContain('生成中断')

    wrapper.unmount()
  })

  it('右边缘把手计入连续性待裁定数并使用语义 hover 色', async () => {
    setInnerWidth(1180)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, pendingContinuityCount: 2 }),
      chapter(2, 'PENDING'),
    ]))

    const { wrapper } = await mountWorkspace({ defaultMode: 'cockpit' })
    const handle = wrapper.find('[data-rail-handle]')
    expect(handle.exists()).toBe(true)
    expect(handle.text()).toContain('待办 2')
    expect(handle.classes()).toContain('hover:bg-ink-indigo/90')
    expect(handle.classes()).not.toContain('hover:bg-[#243447]')
    wrapper.unmount()
  })

  it('驾驶舱切换至无候选章时清空 ReviewReasons 残留且不发起候选请求', async () => {
    setInnerWidth(1440)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, continuityReady: true }),
      chapter(2, 'PENDING', { candidateId: null }),
    ]))
    api.getRunChapterCandidate.mockImplementation((_b: number, _r: number, key: string) => (
      Promise.resolve({
        ...candidateVo(key === 'k1' ? 11 : 21),
        review: {
          approved: false,
          overallScore: 70,
          issues: [{ severity: 'HIGH', type: 'PACING', problem: '首章铺陈过长', evidence: '开篇三段', suggestion: '压缩' }],
        },
      } as BookRunCandidate)
    ))

    const { wrapper, store } = await mountWorkspace({ withShell: true, shellMode: 'cockpit' })
    store.selectOrdinal(1)
    await flushPromises()
    await wrapper.find('[data-rail-tab="evidence"]').trigger('click')
    expect(wrapper.find('[data-review-card]').exists()).toBe(true)
    const callsAfterCh1 = api.getRunChapterCandidate.mock.calls.length

    store.selectOrdinal(2)
    await flushPromises()
    expect(api.getRunChapterCandidate.mock.calls.length).toBe(callsAfterCh1)
    expect(wrapper.find('[data-review-card]').exists()).toBe(false)
    expect(wrapper.find('[data-evidence-empty]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('中宽屏定位证据关闭抽屉；存在 role="dialog" 时 Escape 不退出专注态；窄屏定位证据写入 history state', async () => {
    setInnerWidth(1180)
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'NEEDS_ATTENTION', { candidateId: 11, continuityReady: false, pendingContinuityCount: 1 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11,
      revision: 1,
      draftId: 61,
      expectedContentRevision: 1,
      text: '第一段。\n\n关键证据句。\n\n第三段。',
      snapshotId: 1,
      fingerprint: 'fp-11',
      continuity: {
        status: 'BLOCKED',
        report: {
          summary: '1 项阻断',
          checks: [{ checkId: 'chk-1', kind: 'TIMELINE', description: '冲突', verdict: 'BLOCKED', reason: '关键证据句' }],
        },
      },
    } as BookRunCandidate)

    const mid = await mountWorkspace({ defaultMode: 'reader' })
    await mid.wrapper.find('[data-rail-handle]').trigger('click')
    await flushPromises()
    expect(mid.wrapper.find('[data-rail-scrim]').exists()).toBe(true)
    await mid.wrapper.find('[data-b1-locate]').trigger('click')
    await flushPromises()
    expect(mid.wrapper.find('[data-rail-scrim]').exists()).toBe(false)

    // 专注态下存在 role="dialog" 弹窗时按 Escape 不退出 focusMode
    await mid.wrapper.find('[data-focus-toggle]').trigger('click')
    await nextTick()
    const root = mid.wrapper.find('[data-studio-workspace]')
    expect(root.attributes('data-focus')).toBe('true')
    const fakeDialog = document.createElement('div')
    fakeDialog.setAttribute('role', 'dialog')
    document.body.appendChild(fakeDialog)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(root.attributes('data-focus')).toBe('true')
    fakeDialog.remove()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(root.attributes('data-focus')).toBeUndefined()
    mid.wrapper.unmount()

    // 窄屏驾驶舱内定位证据切至详情并写入 history state
    setInnerWidth(600)
    window.history.replaceState({}, '')
    const narrow = await mountWorkspace({ narrow: true, withShell: true, shellMode: 'cockpit' })
    narrow.wrapper.findComponent(WorkRail).vm.$emit('locate-evidence', '关键证据句')
    await flushPromises()
    await nextTick()
    expect(narrow.wrapper.find('[data-studio-workspace]').attributes('data-mobile-view')).toBe('detail')
    expect(window.history.state?.lingmoStudioDetail).toBe(true)
    narrow.wrapper.unmount()
  })
})
