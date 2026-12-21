import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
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
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() }),
}))

import StudioWorkspace from '../StudioWorkspace.vue'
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
  historyEvents: { count: number }
  locateEvents: { count: number }
}

async function mountWorkspace(options: { narrow?: boolean } = {}): Promise<Mounted> {
  if (options.narrow) setInnerWidth(600)
  const historyEvents = { count: 0 }
  let store!: ReturnType<typeof provideWholeBook>
  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      void store.init()
      return () => h(StudioWorkspace, {
        bookName: '长夜更夫',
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
  return { wrapper, store, historyEvents, locateEvents: { count: 0 } }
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

    const { wrapper, store, historyEvents } = await mountWorkspace()

    const root = wrapper.find('[data-studio-workspace]')
    expect(root.classes()).toContain('lg:grid-cols-[280px_minmax(0,1fr)]')
    expect(root.classes()).toContain('min-[1120px]:grid-cols-[280px_minmax(0,1fr)_360px]')
    expect(root.classes()).toContain('xl:grid-cols-[318px_minmax(0,1fr)_360px]')
    expect(root.classes()).toContain('2xl:grid-cols-[340px_minmax(0,1fr)_380px]')
    expect(wrapper.find('[data-work-rail-pane]').exists()).toBe(true)
    const spinePane = wrapper.find('[data-spine-pane]')
    const runPane = wrapper.find('[data-run-pane]')
    expect(spinePane.classes()).toContain('overflow-y-auto')
    expect(runPane.classes()).toContain('overflow-y-auto')
    expect(runPane.html()).toContain('max-w-[760px]')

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

    const { wrapper } = await mountWorkspace()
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

    const { wrapper, store } = await mountWorkspace()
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

    const { wrapper } = await mountWorkspace()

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

    const { wrapper } = await mountWorkspace({ narrow: true })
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

  it('无任务：右栏只保留生成表单，左栏待写章目可选中但不改动表单', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([])

    const { wrapper, store } = await mountWorkspace()

    expect(wrapper.find('[data-spine-pane] [data-run-start]').exists()).toBe(false)
    expect(wrapper.find('[data-run-pane] [data-run-start]').exists()).toBe(true)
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
})
