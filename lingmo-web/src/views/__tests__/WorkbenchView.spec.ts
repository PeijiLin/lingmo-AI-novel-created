import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({
  listAuthorBooks: vi.fn(),
  listCategories: vi.fn(),
  createBook: vi.fn(),
}))
const wholeBook = vi.hoisted(() => ({
  createBookPlan: vi.fn(),
  isWholeBookUnavailable: vi.fn(() => false),
}))
vi.mock('@/api/books', () => books)
vi.mock('@/api/wholeBook', () => wholeBook)
vi.mock('@/composables/useBookPlan', () => ({
  planStorageKey: (bookId: number) => `lingmo:book-plan:${bookId}`,
}))
vi.mock('@/composables/useAuth', () => ({ useAuth: () => ({ store: { userId: 3 } }) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import WorkbenchView from '../WorkbenchView.vue'

describe('WorkbenchView 服务未启动错误态', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('连接失败时显示“服务连接中”而不是 HTTP 500', async () => {
    books.listAuthorBooks.mockRejectedValue(new TypeError('Failed to fetch'))
    books.listCategories.mockRejectedValue(new TypeError('Failed to fetch'))
    const wrapper = mount(WorkbenchView, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('服务连接中')
    expect(wrapper.text()).not.toContain('HTTP 500')
    wrapper.unmount()
  })

  it('退避重试耗尽后给出终态，手动重试可恢复', async () => {
    vi.useFakeTimers()
    try {
      books.listAuthorBooks.mockRejectedValue(new TypeError('Failed to fetch'))
      books.listCategories.mockRejectedValue(new TypeError('Failed to fetch'))
      const wrapper = mount(WorkbenchView, {
        global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
      })
      await flushPromises()
      expect(wrapper.text()).toContain('正在自动重试')

      // 1s / 2s / 4s 三轮退避全部失败
      await vi.advanceTimersByTimeAsync(1000)
      await vi.advanceTimersByTimeAsync(2000)
      await vi.advanceTimersByTimeAsync(4000)

      expect(wrapper.text()).toContain('仍无法连接服务')
      expect(wrapper.text()).not.toContain('正在自动重试')

      // 手动重试成功后连接态清除
      books.listAuthorBooks.mockResolvedValue([])
      await wrapper.find('[data-service-unavailable] button').trigger('click')
      await flushPromises()
      expect(wrapper.find('[data-service-unavailable]').exists()).toBe(false)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })
})

describe('WorkbenchView AI 整书创作入口', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  function mountView() {
    return mount(WorkbenchView, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
  }

  it('主页展示整书创作入口', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.find('[data-whole-book-entry]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('填书名/简介创建：建书 → 发起规划 → 写入恢复键（跳转整书工作室）', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    books.createBook.mockResolvedValue({ id: 42, bookName: '测试整书' })
    wholeBook.createBookPlan.mockResolvedValue({ id: 7, status: 'GENERATING' })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('[data-whole-book-entry]').trigger('click')
    // Dialog 内容 teleport 到 body：以组件内状态断言已打开
    expect((wrapper.vm as unknown as { wholeCreateOpen: boolean }).wholeCreateOpen).toBe(true)

    // Dialog 表单控件挂到 body：直接改组件 reactive 状态再提交
    const vm = wrapper.vm as unknown as {
      wholeForm: Record<string, string>
      handleWholeCreate: () => Promise<void>
    }
    vm.wholeForm.bookName = '测试整书'
    vm.wholeForm.bookDesc = '一个关于旧邮差的故事'
    await vm.handleWholeCreate()
    await flushPromises()

    expect(books.createBook).toHaveBeenCalledWith(expect.objectContaining({ bookName: '测试整书' }))
    expect(wholeBook.createBookPlan).toHaveBeenCalledWith(42, expect.objectContaining({
      intent: expect.objectContaining({ synopsis: '一个关于旧邮差的故事', chapterCount: 12 }),
    }))
    expect(localStorage.getItem('lingmo:book-plan:42')).toBe('7')
    wrapper.unmount()
  })

  it('整书能力未开放（40400）：建书成功后降级进普通创作台，不丢作品', async () => {
    books.listAuthorBooks.mockResolvedValue([])
    books.listCategories.mockResolvedValue({})
    books.createBook.mockResolvedValue({ id: 43, bookName: '降级测试' })
    wholeBook.isWholeBookUnavailable.mockReturnValue(true)
    wholeBook.createBookPlan.mockRejectedValue(Object.assign(new Error('未开放'), { code: 40400 }))

    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      wholeForm: Record<string, string>
      handleWholeCreate: () => Promise<void>
    }
    vm.wholeForm.bookName = '降级测试'
    vm.wholeForm.bookDesc = '简介'
    await vm.handleWholeCreate()
    await flushPromises()

    // 建书已成功、规划未发起：不写恢复键
    expect(localStorage.getItem('lingmo:book-plan:43')).toBeNull()
    wrapper.unmount()
  })
})
