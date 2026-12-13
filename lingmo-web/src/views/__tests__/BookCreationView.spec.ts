import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
const wholeBook = vi.hoisted(() => ({
  listBookRuns: vi.fn(),
  // P1 设定集：面板挂载后 restore 会拉 latest（默认空态）
  getLatestBookBible: vi.fn(),
  generateBookBible: vi.fn(),
  getBookBible: vi.fn(),
  editBookBible: vi.fn(),
  confirmBookBible: vi.fn(),
  applyBookBible: vi.fn(),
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
}))

import BookCreationView from '../BookCreationView.vue'

describe('BookCreationView · A6 整书创作工作室', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeQuery.query = {}
    books.getBookInfo.mockResolvedValue({ id: 8, bookName: '长夜孤城', bookDesc: '一段想说的话' })
    wholeBook.listBookRuns.mockResolvedValue([])
    wholeBook.getLatestBookBible.mockResolvedValue(null)
  })

  it('加载作品并切换规划/导演工作区', async () => {
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          StoryBiblePanel: { template: '<div data-bible-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(books.getBookInfo).toHaveBeenCalledWith(8)
    expect(wrapper.text()).toContain('长夜孤城')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(true)

    await wrapper.find('[data-tab="director"]').trigger('click')

    expect(wrapper.find('[data-director-stub]').isVisible()).toBe(true)
    wrapper.unmount()
  })

  it('P1 设定集页签可切换并挂载 StoryBiblePanel', async () => {
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          StoryBiblePanel: { template: '<div data-bible-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    function bibleHiddenByStyle(): boolean {
      const stubEl = wrapper.find('[data-bible-stub]')
      let node: Element | null = stubEl.exists() ? stubEl.element : null
      while (node) {
        if ((node as HTMLElement).style.display === 'none') return true
        node = node.parentElement
      }
      return false
    }

    expect(wrapper.find('[data-bible-stub]').exists()).toBe(true)
    expect(bibleHiddenByStyle()).toBe(true)

    await wrapper.find('[data-tab="bible"]').trigger('click')
    await flushPromises()

    const bibleTab = wrapper.findAll('[role="tab"]').find((t) => t.attributes('data-tab') === 'bible')
    expect(bibleTab?.attributes('aria-selected')).toBe('true')
    expect(bibleHiddenByStyle()).toBe(false)
    wrapper.unmount()
  })

  it('整书功能未启用（HTTP 404）时显式提示而不是空白面板', async () => {
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('请求失败'), { status: 404 }))
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          StoryBiblePanel: { template: '<div data-bible-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('整书创作功能尚未启用')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('整书功能未启用（统一信封 40400，HTTP 200）时同样显式提示', async () => {
    // 2b3b0dc 起：无匹配路径统一返回 HTTP 200 + code 40400，不能再依赖裸 404 状态码
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('请求数据不存在'), { code: 40400, status: 200 }))
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          StoryBiblePanel: { template: '<div data-bible-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('整书创作功能尚未启用')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('其他错误（非未启用）不误判为功能关闭', async () => {
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('服务异常'), { code: 50000, status: 500 }))
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          StoryBiblePanel: { template: '<div data-bible-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).not.toContain('整书创作功能尚未启用')
    wrapper.unmount()
  })

  it('已有整书任务时默认落导演页签', async () => {
    wholeBook.listBookRuns.mockResolvedValue([{ id: 3, status: 'RUNNING' }])
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          StoryBiblePanel: { template: '<div data-bible-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    const directorTab = wrapper.findAll('[role="tab"]').find((t) => t.text().includes('导演'))
    expect(directorTab?.attributes('aria-selected')).toBe('true')
    wrapper.unmount()
  })

  it('通知深链带 authorRequest 时直达导演页签', async () => {
    routeQuery.query = { authorRequest: 'r-1' }
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          DirectorConsole: { props: ['bookId', 'focusRequestId'], template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    const directorTab = wrapper.findAll('[role="tab"]').find((t) => t.text().includes('导演'))
    expect(directorTab?.attributes('aria-selected')).toBe('true')
    wrapper.unmount()
  })
})
