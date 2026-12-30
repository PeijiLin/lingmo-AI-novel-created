import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { injectStudioShell } from '@/components/wholebook/studioShell'

const books = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
const toastMock = vi.hoisted(() => ({
  error: vi.fn(),
  success: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))
const wholeBook = vi.hoisted(() => ({
  listBookRuns: vi.fn(),
  listBookPlans: vi.fn(),
  getCreationCapabilities: vi.fn(),
  getBookReview: vi.fn(),
  listDirectorDecisions: vi.fn(),
  getRunActivity: vi.fn(),
  getBookRun: vi.fn(),
  getBookPlan: vi.fn(),
  // 与真实实现对齐：信封 code 40400 = 整书功能未启用
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))
vi.mock('@/api/books', () => books)
vi.mock('@/api/wholeBook', () => wholeBook)
const routeQuery = vi.hoisted(() => ({ query: {} as Record<string, string> }))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => routeQuery,
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => toastMock,
  toast: toastMock,
}))

import BookCreationView from '../BookCreationView.vue'

/** 探测 studioShell 上下文的 stub，验证顶栏与工作区的模式及 todoOpenTick 联动 */
const WholeBookStudioStub = defineComponent({
  name: 'WholeBookStudio',
  props: {
    bookId: { type: Number, required: true },
    bookDesc: { type: String, default: undefined },
    bookName: { type: String, default: undefined },
  },
  setup(props) {
    const shell = injectStudioShell()
    return () => h('div', {
      'data-plan-stub': '',
      'data-book-name': props.bookName ?? '',
      'data-shell-mode': shell?.workspaceMode.value ?? '',
      'data-shell-todo-tick': String(shell?.todoOpenTick.value ?? 0),
    })
  },
})

const stubs = {
  WholeBookStudio: WholeBookStudioStub,
  StoryBiblePanel: { props: ['bookId'], template: '<div data-bible-stub />' },
  DirectorBoard: {
    props: ['bookId', 'focusRequestId'],
    template: '<div data-director-stub :data-focus-request="focusRequestId ?? \'\'" />',
  },
  RouterLink: { template: '<a><slot /></a>' },
}

function makePlan(id: number, status: 'DRAFT' | 'CONFIRMED' | 'GENERATING' | 'FAILED', revision = 2) {
  return {
    id,
    bookId: 8,
    revision,
    version: 3,
    status,
    intent: { synopsis: '雨夜小城', targetTotalWords: 30000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      volumes: [],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
  }
}

function makeRunDetail(planId = 31, overrides: Record<string, unknown> = {}) {
  return {
    run: {
      id: 7,
      bookId: 8,
      planId,
      planVersion: 3,
      version: 1,
      startOrdinal: 1,
      endOrdinal: 2,
      status: 'PAUSED',
      actions: ['pause', 'resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
    },
    chapters: [
      { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, targetWords: 2500, actualWords: 2400 },
      { chapterKey: 'k2', ordinal: 2, status: 'PENDING', attempt: 1, targetWords: 2500, actualWords: 0 },
    ],
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
    ...overrides,
  }
}

function mountView() {
  return mount(BookCreationView, {
    props: { id: '8' },
    attachTo: document.body,
    global: { stubs },
  })
}

describe('BookCreationView · 统一顶栏与懒加载抽屉', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeQuery.query = {}
    localStorage.clear()
    document.body.innerHTML = ''
    books.getBookInfo.mockResolvedValue({ id: 8, bookName: '长夜孤城', bookDesc: '一段想说的话' })
    wholeBook.listBookPlans.mockResolvedValue([])
    wholeBook.listBookRuns.mockResolvedValue([])
    wholeBook.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    wholeBook.getRunActivity.mockResolvedValue({
      current: {},
      progress: { adopted: 0, ready: 1, running: 0, pending: 1, total: 2 },
      events: [],
    })
  })

  it('无任务初始态：无顶栏三页签与模式切换，设定集与导演记录抽屉按需挂载且互斥', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(books.getBookInfo).toHaveBeenCalledWith(8)
    expect(wholeBook.listBookPlans).toHaveBeenCalledWith(8, 20)
    expect(wholeBook.listBookRuns).toHaveBeenCalledWith(8, 10)
    expect(wrapper.text()).toContain('长夜孤城')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(true)
    expect(wrapper.find('[data-plan-stub]').attributes('data-book-name')).toBe('长夜孤城')

    // 取消顶栏三页签切分，无任务时不展示驾驶舱/审阅切换器
    expect(wrapper.findAll('[role="tab"]')).toHaveLength(0)
    expect(wrapper.find('[data-workspace-mode-cockpit]').exists()).toBe(false)
    expect(wrapper.find('[data-workspace-mode-reader]').exists()).toBe(false)
    expect(wrapper.find('[data-return-active-run]').exists()).toBe(false)

    // 抽屉默认不挂载内部面板
    expect(document.body.querySelector('[data-bible-stub]')).toBeNull()
    expect(document.body.querySelector('[data-director-stub]')).toBeNull()

    // 打开设定集 → 挂载 StoryBiblePanel
    await wrapper.find('[data-open-bible]').trigger('click')
    await flushPromises()
    expect(document.body.querySelector('[data-bible-stub]')).not.toBeNull()
    expect(document.body.querySelector('[data-director-stub]')).toBeNull()

    // 打开导演记录 → 自动关闭设定集并挂载 DirectorBoard
    await wrapper.find('[data-open-director]').trigger('click')
    await flushPromises()
    expect(document.body.querySelector('[data-director-stub]')).not.toBeNull()
    expect(document.body.querySelector('[data-bible-stub]')).toBeNull()
    wrapper.unmount()
  })

  it('已有确认版规划与任务（无 query）：落全景驾驶舱且绝不自动弹出导演记录抽屉', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    wholeBook.getBookPlan.mockResolvedValue(makePlan(31, 'CONFIRMED'))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31))

    const wrapper = mountView()
    await flushPromises()

    const cockpitBtn = wrapper.find('[data-workspace-mode-cockpit]')
    const readerBtn = wrapper.find('[data-workspace-mode-reader]')
    expect(cockpitBtn.exists()).toBe(true)
    expect(readerBtn.exists()).toBe(true)
    expect(cockpitBtn.attributes('data-state')).toBe('on')
    expect(wrapper.find('[data-plan-stub]').attributes('data-shell-mode')).toBe('cockpit')
    expect(document.body.querySelector('[data-director-stub]')).toBeNull()

    // 切到章节审阅再切回驾驶舱
    await readerBtn.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-plan-stub]').attributes('data-shell-mode')).toBe('reader')
    await cockpitBtn.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-plan-stub]').attributes('data-shell-mode')).toBe('cockpit')
    wrapper.unmount()
  })

  it('?chapter=N 深链：合法章号切到章节审阅模式，非法章号停留在全景驾驶舱', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    routeQuery.query = { chapter: '2' }
    wholeBook.getBookPlan.mockResolvedValue(makePlan(31, 'CONFIRMED'))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31))

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.find('[data-workspace-mode-reader]').attributes('data-state')).toBe('on')
    expect(wrapper.find('[data-plan-stub]').attributes('data-shell-mode')).toBe('reader')
    expect(document.body.querySelector('[data-director-stub]')).toBeNull()
    wrapper.unmount()

    routeQuery.query = { chapter: '99' }
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    const invalid = mountView()
    await flushPromises()

    expect(invalid.find('[data-workspace-mode-cockpit]').attributes('data-state')).toBe('on')
    expect(invalid.find('[data-plan-stub]').attributes('data-shell-mode')).toBe('cockpit')
    invalid.unmount()
  })

  it('活动任务与非确认版规划并存：顶栏隐藏模式切换并显示返回当前任务按钮，点击切回 run.planId', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '40')
    wholeBook.getBookPlan
      .mockResolvedValueOnce(makePlan(40, 'DRAFT', 4))
      .mockResolvedValueOnce(makePlan(31, 'CONFIRMED', 3))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31))

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.find('[data-workspace-mode-cockpit]').exists()).toBe(false)
    expect(wrapper.find('[data-workspace-mode-reader]').exists()).toBe(false)
    const backBtn = wrapper.find('[data-return-active-run]')
    expect(backBtn.exists()).toBe(true)
    expect(backBtn.text()).toContain('返回当前任务 #7')

    await backBtn.trigger('click')
    await flushPromises()
    expect(wholeBook.getBookPlan).toHaveBeenCalledWith(8, 31)
    expect(wrapper.find('[data-return-active-run]').exists()).toBe(false)
    expect(wrapper.find('[data-workspace-mode-cockpit]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('?authorRequest 深链（确认版 + 活动任务）：留在统一工作区递增 todoOpenTick，失效时告警提示', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    routeQuery.query = { authorRequest: 'r-1' }
    wholeBook.getBookPlan.mockResolvedValue(makePlan(31, 'CONFIRMED'))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31, { pending: null }))

    const wrapper = mountView()
    await flushPromises()

    expect(document.body.querySelector('[data-director-stub]')).toBeNull()
    expect(wrapper.find('[data-plan-stub]').attributes('data-shell-todo-tick')).toBe('1')
    expect(toastMock.warning).toHaveBeenCalledWith('该卡点已处理或已失效', expect.any(String))

    // 之后手动打开导演记录抽屉时不得透传 focusRequestId（避免重复弹失效告警）
    await wrapper.find('[data-open-director]').trigger('click')
    await flushPromises()
    const openedDirector = document.body.querySelector('[data-director-stub]')
    expect(openedDirector).not.toBeNull()
    expect(openedDirector?.getAttribute('data-focus-request')).toBe('')
    wrapper.unmount()

    // 卡点仍有效时不弹失效提示
    vi.clearAllMocks()
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    wholeBook.getBookPlan.mockResolvedValue(makePlan(31, 'CONFIRMED'))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31, {
      pending: { authorRequest: { requestId: 'r-1', version: 1, kind: 'QUESTION', prompt: '如何收束？' } },
    }))
    const valid = mountView()
    await flushPromises()

    expect(valid.find('[data-plan-stub]').attributes('data-shell-todo-tick')).toBe('1')
    expect(valid.find('[data-open-director]').attributes('aria-label')).toContain('有待处理卡点或提案')
    expect(valid.find('[data-director-pending-dot]').attributes('aria-hidden')).toBe('true')
    expect(toastMock.warning).not.toHaveBeenCalled()
    valid.unmount()
  })

  it('?authorRequest 深链（草稿版 + 活动任务）：先切回 run.planId，失败则兜底打开导演记录抽屉', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '40')
    routeQuery.query = { authorRequest: 'r-1' }
    wholeBook.getBookPlan
      .mockResolvedValueOnce(makePlan(40, 'DRAFT', 4))
      .mockResolvedValueOnce(makePlan(31, 'CONFIRMED', 3))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31, {
      pending: { authorRequest: { requestId: 'r-1', version: 1, kind: 'QUESTION', prompt: '如何收束？' } },
    }))

    const switched = mountView()
    await flushPromises()
    expect(wholeBook.getBookPlan).toHaveBeenCalledWith(8, 31)
    expect(switched.find('[data-plan-stub]').attributes('data-shell-todo-tick')).toBe('1')
    expect(document.body.querySelector('[data-director-stub]')).toBeNull()
    switched.unmount()

    // 切换失败 → 打开导演记录抽屉兜底，避免作者被困
    vi.clearAllMocks()
    document.body.innerHTML = ''
    localStorage.setItem('guest:lingmo:book-plan:8', '40')
    wholeBook.getBookPlan
      .mockResolvedValueOnce(makePlan(40, 'DRAFT', 4))
      .mockRejectedValue(new Error('网络中断'))
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue(makeRunDetail(31))

    const fallback = mountView()
    await flushPromises()
    expect(wholeBook.getBookPlan).toHaveBeenCalledWith(8, 31)
    const directorStub = document.body.querySelector('[data-director-stub]')
    expect(directorStub).not.toBeNull()
    expect(directorStub?.getAttribute('data-focus-request')).toBe('r-1')

    // 关闭抽屉后重新打开，focusRequestId 应已清空避免重复告警
    const closeBtn = document.body.querySelector('[aria-label="关闭"]') as HTMLButtonElement | null
    if (closeBtn) {
      closeBtn.click()
    } else {
      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    }
    await flushPromises()
    await fallback.find('[data-open-director]').trigger('click')
    await flushPromises()
    expect(document.body.querySelector('[data-director-stub]')?.getAttribute('data-focus-request')).toBe('')
    fallback.unmount()
  })

  it('规划与任务均未启用（40400）时显式提示而不是空白面板', async () => {
    wholeBook.listBookPlans.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400, status: 200 }))
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400, status: 200 }))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('整书创作功能尚未启用')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(false)
    expect(wrapper.find('[data-open-bible]').exists()).toBe(false)
    expect(wrapper.find('[data-open-director]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('其他错误（非未启用）不误判为功能关闭', async () => {
    wholeBook.listBookPlans.mockRejectedValue(Object.assign(new Error('服务异常'), { code: 50000, status: 500 }))
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('服务异常'), { code: 50000, status: 500 }))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).not.toContain('整书创作功能尚未启用')
    wrapper.unmount()
  })
})
