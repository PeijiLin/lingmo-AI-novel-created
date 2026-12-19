import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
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
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import BookCreationView from '../BookCreationView.vue'

const stubs = {
  WholeBookStudio: {
    props: ['bookId', 'bookDesc', 'bookName'],
    template: '<div data-plan-stub :data-book-name="bookName" />',
  },
  StoryBiblePanel: { props: ['bookId'], template: '<div data-bible-stub />' },
  DirectorBoard: { props: ['bookId', 'focusRequestId'], template: '<div data-director-stub />' },
  RouterLink: { template: '<a><slot /></a>' },
}

describe('BookCreationView · 整书创作工作室（重构版）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeQuery.query = {}
    localStorage.clear()
    books.getBookInfo.mockResolvedValue({ id: 8, bookName: '长夜孤城', bookDesc: '一段想说的话' })
    wholeBook.listBookPlans.mockResolvedValue([])
    wholeBook.listBookRuns.mockResolvedValue([])
    wholeBook.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
  })

  it('加载作品与整书状态：规划/任务恢复并行，默认规划工作区', async () => {
    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    expect(books.getBookInfo).toHaveBeenCalledWith(8)
    expect(wholeBook.listBookPlans).toHaveBeenCalledWith(8, 20)
    expect(wholeBook.listBookRuns).toHaveBeenCalledWith(8, 10)
    expect(wrapper.text()).toContain('长夜孤城')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(true)
    expect(wrapper.find('[data-plan-stub]').attributes('data-book-name')).toBe('长夜孤城')
    // 全高不滚动页壳 + 工作区填满剩余高度（无右侧说明栏）
    const shell = wrapper.find('[data-book-creation-view]')
    expect(shell.classes()).toContain('h-dvh')
    expect(shell.classes()).toContain('overflow-hidden')
    expect(wrapper.find('[aria-label="创作模式说明"]').exists()).toBe(false)
    const workspace = wrapper.find('[aria-label="规划与生成"]')
    expect(workspace.classes()).toContain('min-h-0')
    expect(workspace.classes()).toContain('flex-1')
    expect(workspace.classes()).toContain('overflow-hidden')
    wrapper.unmount()
  })

  it('页签按需挂载：切到设定集才出现，导演同理', async () => {
    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    expect(wrapper.find('[data-bible-stub]').exists()).toBe(false)
    expect(wrapper.find('[data-director-stub]').exists()).toBe(false)

    await wrapper.find('[data-tab="bible"]').trigger('click')
    expect(wrapper.find('[data-bible-stub]').exists()).toBe(true)
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(false)

    await wrapper.find('[data-tab="director"]').trigger('click')
    expect(wrapper.find('[data-director-stub]').exists()).toBe(true)
    await wrapper.find('[data-tab="workspace"]').trigger('click')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('规划与任务均未启用（40400）时显式提示而不是空白面板', async () => {
    wholeBook.listBookPlans.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400, status: 200 }))
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400, status: 200 }))
    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    expect(wrapper.text()).toContain('整书创作功能尚未启用')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('其他错误（非未启用）不误判为功能关闭', async () => {
    wholeBook.listBookPlans.mockRejectedValue(Object.assign(new Error('服务异常'), { code: 50000, status: 500 }))
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('服务异常'), { code: 50000, status: 500 }))
    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    expect(wrapper.text()).not.toContain('整书创作功能尚未启用')
    wrapper.unmount()
  })

  it('已有整书任务时默认落导演页签', async () => {
    wholeBook.listBookRuns.mockResolvedValue([{ id: 3, status: 'RUNNING' }])
    wholeBook.getBookRun.mockResolvedValue({
      run: { id: 3, planId: 1, planVersion: 1, status: 'RUNNING', version: 1, startOrdinal: 1, endOrdinal: 3, actions: ['pause'] },
      chapters: [],
      totalTokens: 100,
      usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    })
    wholeBook.getRunActivity.mockResolvedValue({ current: {}, progress: { adopted: 0, ready: 0, running: 1, pending: 2, total: 3 }, events: [] })
    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    const directorTab = wrapper.findAll('[role="tab"]').find((t) => t.text().includes('导演'))
    expect(directorTab?.attributes('aria-selected')).toBe('true')
    wrapper.unmount()
  })

  it('通知深链带 authorRequest 时直达导演页签', async () => {
    routeQuery.query = { authorRequest: 'r-1' }
    wholeBook.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    const directorTab = wrapper.findAll('[role="tab"]').find((t) => t.text().includes('导演'))
    expect(directorTab?.attributes('aria-selected')).toBe('true')
    wrapper.unmount()
  })

  it('?chapter=N 深链：合法章号直达规划工作区（即使已有任务）；非法值忽略走默认', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    routeQuery.query = { chapter: '2' }
    wholeBook.getBookPlan.mockResolvedValue({
      id: 31, bookId: 8, revision: 2, version: 3, status: 'CONFIRMED',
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
    })
    wholeBook.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    wholeBook.getBookRun.mockResolvedValue({
      run: {
        id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
        startOrdinal: 1, endOrdinal: 2, status: 'PAUSED',
        actions: ['pause', 'resume', 'cancel'], policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      },
      chapters: [
        { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, targetWords: 2500, actualWords: 2400 },
        { chapterKey: 'k2', ordinal: 2, status: 'PENDING', attempt: 1, targetWords: 2500, actualWords: 0 },
      ],
      totalTokens: 100,
      usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
      pending: null,
    })
    wholeBook.getRunActivity.mockResolvedValue({
      current: {}, progress: { adopted: 0, ready: 1, running: 0, pending: 1, total: 2 }, events: [],
    })

    const wrapper = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()

    const workspaceTab = wrapper.findAll('[role="tab"]').find((t) => t.text().includes('规划与生成'))
    expect(workspaceTab?.attributes('aria-selected')).toBe('true')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(true)
    wrapper.unmount()

    // 非法章号：忽略并回到「已有任务默认落导演页签」规则
    routeQuery.query = { chapter: '99' }
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    const invalid = mount(BookCreationView, { props: { id: '8' }, global: { stubs } })
    await flushPromises()
    const directorTab = invalid.findAll('[role="tab"]').find((t) => t.text().includes('导演'))
    expect(directorTab?.attributes('aria-selected')).toBe('true')
    invalid.unmount()
  })
})

