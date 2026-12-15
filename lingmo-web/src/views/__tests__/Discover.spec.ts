import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const booksApi = vi.hoisted(() => ({ listCategories: vi.fn(), pageBooks: vi.fn(), searchBooks: vi.fn() }))
vi.mock('@/api/books', () => booksApi)
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {} }),
  RouterLink: {
    props: ['to'],
    template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
  },
}))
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

    expect(booksApi.searchBooks).toHaveBeenCalledWith('雾港', 1, 24, 'LATEST')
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

    expect(booksApi.searchBooks).toHaveBeenCalledWith('雾', 1, 24, 'LATEST')
    wrapper.unmount()
  })

  it('「加载更多」翻到第二页追加书目，全部显示后不再提供翻页', async () => {
    booksApi.pageBooks
      .mockResolvedValueOnce({ records: [{ id: 1, bookName: '甲书' }], total: 2 })
      .mockResolvedValueOnce({ records: [{ id: 2, bookName: '乙书' }], total: 2 })
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('甲书')
    expect(wrapper.text()).not.toContain('乙书')

    await wrapper.findAll('button').find((b) => b.text().includes('加载更多'))!.trigger('click')
    await flushPromises()

    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ pageNum: 2, pageSize: 24 }))
    expect(wrapper.text()).toContain('甲书')
    expect(wrapper.text()).toContain('乙书')
    expect(wrapper.text()).toContain('已显示全部')
    wrapper.unmount()
  })

  it('切换排序后按新排序重新拉取第一页', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ sortMode: 'LATEST', pageNum: 1 }))

    await wrapper.get('select[aria-label="排序方式"]').setValue('HOTTEST')
    await flushPromises()

    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ sortMode: 'HOTTEST', pageNum: 1 }))
    wrapper.unmount()
  })

  it('在途慢响应回来时不会覆盖更新的请求结果（序号守卫）', async () => {
    const resolvers: Array<(v: any) => void> = []
    booksApi.pageBooks.mockImplementation(() => new Promise((resolve) => { resolvers.push(resolve) }))
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises() // 等 onMounted 发出首个在途请求
    resolvers[0]!({ records: [{ id: 1, bookName: '初始结果' }], total: 1 })
    await flushPromises()
    expect(wrapper.text()).toContain('初始结果')

    // 连续切换两次排序：产生两个在途请求 A（旧）、B（新）
    await wrapper.get('select[aria-label="排序方式"]').setValue('HOTTEST')
    await wrapper.get('select[aria-label="排序方式"]').setValue('WORD_COUNT')
    expect(resolvers.length).toBe(3)

    // 新请求 B 先回，旧请求 A 后回（乱序到达）
    resolvers[2]!({ records: [{ id: 3, bookName: '新排序结果' }], total: 1 })
    await flushPromises()
    resolvers[1]!({ records: [{ id: 2, bookName: '旧排序结果' }], total: 1 })
    await flushPromises()

    expect(wrapper.text()).toContain('新排序结果')
    expect(wrapper.text()).not.toContain('旧排序结果')
    wrapper.unmount()
  })
})
