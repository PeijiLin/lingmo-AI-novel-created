import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const booksApi = vi.hoisted(() => ({ listCategories: vi.fn(), pageBooks: vi.fn(), searchBooks: vi.fn() }))
vi.mock('@/api/books', () => booksApi)
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }), useRoute: () => ({ query: {} }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import Discover from '../Discover.vue'

describe('Discover · B5 标签筛选', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
    booksApi.listCategories.mockResolvedValue({})
    booksApi.pageBooks.mockResolvedValue({ records: [], total: 0 })
    booksApi.searchBooks.mockResolvedValue({ records: [], total: 0 })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('输入标签防抖后按 tag 拉取书目', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(booksApi.pageBooks).toHaveBeenCalledWith(expect.objectContaining({ categoryId: undefined, tag: undefined }))

    await wrapper.get('input[data-tag-filter]').setValue('悬疑')
    // 防抖窗口内不发请求
    expect(booksApi.pageBooks).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()

    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ tag: '悬疑' }))
    wrapper.unmount()
  })

  it('清空标签后恢复无标签拉取', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    await wrapper.get('input[data-tag-filter]').setValue('悬疑')
    await vi.advanceTimersByTimeAsync(300)
    await wrapper.get('input[data-tag-filter]').setValue('')
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()

    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ tag: undefined }))
    wrapper.unmount()
  })

  it('输入关键词防抖后走搜索接口且空结果展示未找到文案', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    await wrapper.get('input[data-book-search]').setValue('雾港')
    await vi.advanceTimersByTimeAsync(300)
    await flushPromises()

    expect(booksApi.searchBooks).toHaveBeenCalledWith('雾港', 1, 24)
    expect(wrapper.text()).toContain('没有找到相关作品')
    wrapper.unmount()
  })

  it('回车立即触发搜索（不等防抖）', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    await wrapper.get('input[data-book-search]').setValue('雾')
    await wrapper.get('input[data-book-search]').trigger('keyup.enter')
    await flushPromises()

    expect(booksApi.searchBooks).toHaveBeenCalledWith('雾', 1, 24)
    wrapper.unmount()
  })
})
