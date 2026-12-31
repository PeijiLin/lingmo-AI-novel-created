import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { Select } from '@/components/ui'

const routerPush = vi.hoisted(() => vi.fn())
const booksApi = vi.hoisted(() => ({
  listCategories: vi.fn(),
  listRanking: vi.fn(),
  pageBooks: vi.fn(),
  searchBooks: vi.fn(),
}))
vi.mock('@/api/books', () => booksApi)
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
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
    booksApi.listRanking.mockResolvedValue([])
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

  it('不存在原生 <select>，通过 [data-sort-select] 切换排序后按新排序重新拉取第一页', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.find('[data-discover-filter-bar]').exists()).toBe(true)
    expect(wrapper.find('select').exists()).toBe(false)
    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ sortMode: 'LATEST', pageNum: 1 }))

    const sortWrapper = wrapper.get('[data-sort-select]')
    expect(sortWrapper.attributes('aria-label')).toBeUndefined()
    expect(sortWrapper.get('[role="combobox"]').attributes('aria-label')).toBe('排序方式')
    const sortSelect = sortWrapper.findComponent(Select)
    expect(sortSelect.props('options')).toEqual([
      { label: '最新', value: 'LATEST' },
      { label: '最热', value: 'HOTTEST' },
      { label: '字数最多', value: 'WORD_COUNT' },
    ])
    sortSelect.vm.$emit('update:modelValue', 'HOTTEST')
    await flushPromises()

    expect(booksApi.pageBooks).toHaveBeenLastCalledWith(expect.objectContaining({ sortMode: 'HOTTEST', pageNum: 1 }))
    wrapper.unmount()
  })

  it('在途慢响应回来时不会覆盖更新的请求结果（序号守卫）', async () => {
    const resolvers: Array<(v: { records: Array<{ id: number; bookName: string }>; total: number }) => void> = []
    booksApi.pageBooks.mockImplementation(() => new Promise((resolve) => { resolvers.push(resolve) }))
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises() // 等 onMounted 发出首个在途请求
    resolvers[0]!({ records: [{ id: 1, bookName: '初始结果' }], total: 1 })
    await flushPromises()
    expect(wrapper.text()).toContain('初始结果')

    // 连续切换两次排序：产生两个在途请求 A（旧）、B（新）
    const sortWrapper = wrapper.get('[data-sort-select]')
    expect(sortWrapper.attributes('aria-label')).toBeUndefined()
    expect(sortWrapper.get('[role="combobox"]').attributes('aria-label')).toBe('排序方式')
    const sortSelect = sortWrapper.findComponent(Select)
    sortSelect.vm.$emit('update:modelValue', 'HOTTEST')
    await wrapper.vm.$nextTick()
    sortSelect.vm.$emit('update:modelValue', 'WORD_COUNT')
    await wrapper.vm.$nextTick()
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

  it('默认无筛选且 listRanking 返回 >= 2 本时渲染热门作品条带与 /ranking 链接', async () => {
    booksApi.listRanking.mockResolvedValue([
      { id: 101, bookName: '热榜甲', authorName: '作者A' },
      { id: 102, bookName: '热榜乙', authorName: '作者B' },
    ])
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    expect(booksApi.listRanking).toHaveBeenCalledWith(6, 'TOTAL')
    const featured = wrapper.get('[data-discover-featured]')
    expect(featured.text()).toContain('热门作品')
    expect(featured.text()).toContain('热榜甲')
    expect(featured.text()).toContain('热榜乙')
    expect(featured.get('a[href="/ranking"]').text()).toContain('查看全部排行')
    wrapper.unmount()
  })

  it('listRanking 返回 0-1 本或失败时静默隐藏热门作品条带且不阻塞主书目', async () => {
    booksApi.listRanking.mockResolvedValueOnce([{ id: 101, bookName: '孤本' }])
    booksApi.pageBooks.mockResolvedValueOnce({ records: [{ id: 1, bookName: '主书目一' }], total: 1 })
    const wrapper1 = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper1.find('[data-discover-featured]').exists()).toBe(false)
    expect(wrapper1.text()).toContain('主书目一')
    wrapper1.unmount()

    booksApi.listRanking.mockRejectedValueOnce(new Error('ranking unavailable'))
    booksApi.pageBooks.mockResolvedValueOnce({ records: [{ id: 2, bookName: '主书目二' }], total: 1 })
    const wrapper2 = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper2.find('[data-discover-featured]').exists()).toBe(false)
    expect(wrapper2.text()).toContain('主书目二')
    wrapper2.unmount()
  })

  it('切换分类、输入搜索或输入标签后隐藏热门作品条带，清空后恢复', async () => {
    booksApi.listCategories.mockResolvedValue({ 男频: [{ id: 7, categoryName: '玄幻' }] })
    booksApi.listRanking.mockResolvedValue([
      { id: 101, bookName: '热榜甲', authorName: '作者A' },
      { id: 102, bookName: '热榜乙', authorName: '作者B' },
    ])
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(true)

    await wrapper.findAll('nav[aria-label="分类筛选"] button').find((b) => b.text() === '玄幻')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(false)

    await wrapper.findAll('nav[aria-label="分类筛选"] button').find((b) => b.text() === '全部')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(true)

    await wrapper.get('input[data-book-search]').setValue('雾港')
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(false)
    await wrapper.get('input[data-book-search]').setValue('')
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(true)

    await wrapper.get('input[data-tag-filter]').setValue('悬疑')
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(false)
    await wrapper.get('input[data-tag-filter]').setValue('')
    expect(wrapper.find('[data-discover-featured]').exists()).toBe(true)

    wrapper.unmount()
  })

  it('点击顶栏刷新按钮同时重新拉取书目与热门作品榜单', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(booksApi.pageBooks).toHaveBeenCalledTimes(1)
    expect(booksApi.listRanking).toHaveBeenCalledTimes(1)

    const refreshBtn = wrapper.get('button[aria-label="刷新"]')
    expect(refreshBtn.classes()).toContain('liquid-glass-control')
    expect(refreshBtn.classes()).toContain('rounded-full')
    expect(refreshBtn.classes()).toContain('focus-visible:outline-solid')
    await refreshBtn.trigger('click')
    await flushPromises()

    expect(booksApi.pageBooks).toHaveBeenCalledTimes(2)
    expect(booksApi.listRanking).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('吸顶筛选栏使用 top-16 避让液态玻璃顶栏，分类胶囊维护 aria-pressed 与总数展示', async () => {
    booksApi.listCategories.mockResolvedValue({ 男频: [{ id: 7, categoryName: '玄幻' }] })
    booksApi.pageBooks.mockResolvedValue({ records: [{ id: 1, bookName: '甲书' }], total: 1280 })
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    const filterBar = wrapper.get('[data-discover-filter-bar]')
    expect(filterBar.classes()).toContain('top-16')
    expect(filterBar.classes()).not.toContain('top-14')

    const categoryNav = wrapper.get('nav[aria-label="分类筛选"]')
    expect(categoryNav.classes()).toContain('-mx-1')
    expect(categoryNav.classes()).toContain('px-1')
    expect(categoryNav.classes()).toContain('py-1.5')
    expect(categoryNav.classes()).not.toContain('px-0.5')
    expect(categoryNav.classes()).not.toContain('py-0.5')

    const categoryButtons = categoryNav.findAll('button')
    const allBtn = categoryButtons.find((b) => b.text() === '全部')!
    const fantasyBtn = categoryButtons.find((b) => b.text() === '玄幻')!
    expect(allBtn.attributes('aria-pressed')).toBe('true')
    expect(fantasyBtn.attributes('aria-pressed')).toBe('false')
    expect(fantasyBtn.classes()).toContain('liquid-glass-control')
    expect(fantasyBtn.classes()).toContain('focus-visible:outline-solid')

    expect(wrapper.get('[data-discover-total]').text()).toContain('共 1,280 部作品')

    await fantasyBtn.trigger('click')
    await flushPromises()
    expect(allBtn.attributes('aria-pressed')).toBe('false')
    expect(fantasyBtn.attributes('aria-pressed')).toBe('true')
    wrapper.unmount()
  })

  it('编辑精选橱窗渲染点阵舞台、榜首精选聚焦卡与 4 张伴随推荐卡', async () => {
    booksApi.listRanking.mockResolvedValue([
      {
        id: 101,
        bookName: '热榜甲',
        authorName: '作者A',
        categoryName: '悬疑',
        wordCount: 12500,
        visitCount: 83000,
        bookDesc: '一场发生在雾港灯塔下的连环谜案。',
      },
      { id: 102, bookName: '热榜乙', authorName: '作者B', categoryName: '玄幻', wordCount: 5200, bookDesc: '简介乙' },
      { id: 103, bookName: '热榜丙', authorName: '作者C', categoryName: '都市', wordCount: 9800, bookDesc: '简介丙' },
      { id: 104, bookName: '热榜丁', authorName: '作者D', categoryName: '科幻', wordCount: 31000, bookDesc: '简介丁' },
      { id: 105, bookName: '热榜戊', authorName: '作者E', categoryName: '历史', wordCount: 44000, bookDesc: '简介戊' },
      { id: 106, bookName: '热榜己', authorName: '作者F', categoryName: '奇幻', wordCount: 15000, bookDesc: '简介己' },
    ])
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    const featured = wrapper.get('[data-discover-featured]')
    expect(featured.classes()).toContain('stage-dotted-grid')
    expect(featured.text()).toContain('编辑精选')
    expect(featured.text()).toContain('热门作品')
    expect(featured.get('a[href="/ranking"]').text()).toContain('查看全部排行')

    const spotlight = featured.get('[data-discover-spotlight]')
    expect(spotlight.text()).toContain('榜首精选')
    expect(spotlight.text()).toContain('热榜甲')
    expect(spotlight.text()).toContain('作者A')
    expect(spotlight.text()).toContain('悬疑')
    expect(spotlight.text()).toContain('1.3万 字')
    expect(spotlight.text()).toContain('8.3万 阅读')
    expect(spotlight.text()).toContain('一场发生在雾港灯塔下的连环谜案。')
    expect(spotlight.text()).toContain('进入详情试读')
    expect(spotlight.find('a[href="/book/101"]').exists()).toBe(true)

    const picksGrid = featured.get('[data-discover-editorial-picks]')
    expect(picksGrid.classes()).toContain('content-start')
    expect(picksGrid.classes()).toContain('items-start')
    const picks = picksGrid.findAll('[data-discover-editorial-pick]')
    expect(picks).toHaveLength(4)
    expect(picks.map((el) => el.attributes('href'))).toEqual([
      '/book/102',
      '/book/103',
      '/book/104',
      '/book/105',
    ])
    expect(featured.text()).not.toContain('热榜己')
    wrapper.unmount()
  })

  it('书目加载失败时展示错误态并隐藏总数说明', async () => {
    booksApi.pageBooks.mockRejectedValueOnce(new Error('network down'))
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('书目加载失败')
    expect(wrapper.text()).toContain('network down')
    expect(wrapper.find('[data-discover-total]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('顶部分段切换至排行时跳转到 /ranking', async () => {
    const wrapper = mount(Discover, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    await wrapper.findAll('button').find((b) => b.text().trim() === '排行')!.trigger('click')
    await flushPromises()

    expect(routerPush).toHaveBeenCalledWith('/ranking')
    wrapper.unmount()
  })
})
