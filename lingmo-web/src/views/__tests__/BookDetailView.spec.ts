import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const booksApi = vi.hoisted(() => ({
  getBookInfo: vi.fn(),
  pageChapters: vi.fn(),
  exportBook: vi.fn(),
}))
const shelfApi = vi.hoisted(() => ({ addToBookshelf: vi.fn() }))
const commentsApi = vi.hoisted(() => ({
  listBookComments: vi.fn(),
  addBookComment: vi.fn(),
  deleteBookComment: vi.fn(),
}))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/api/books', () => booksApi)
vi.mock('@/api/shelf', () => shelfApi)
vi.mock('@/api/comments', () => commentsApi)
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '6' }, query: {} }),
  useRouter: () => ({ push: vi.fn() }),
}))
const authStore = vi.hoisted(() => ({ isLoggedIn: true, userId: 7, authorId: null as number | null }))
vi.mock('@/composables/useAuth', () => ({
  useAuth: () => ({ store: authStore, logout: vi.fn() }),
}))

import BookDetailView from '../BookDetailView.vue'

function mountDetail() {
  return mount(BookDetailView, {
    global: {
      stubs: {
        AppShell: { template: '<div><slot /></div>' },
        RouterLink: {
          props: ['to'],
          template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
        },
      },
    },
  })
}

describe('BookDetailView · C2 评论+评分', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    authStore.authorId = null
    authStore.isLoggedIn = true
    booksApi.getBookInfo.mockResolvedValue({
      id: 6,
      bookName: '雾港夜行',
      authorName: '执墨君',
      score: 8,
      commentCount: 2,
    })
    booksApi.pageChapters.mockResolvedValue({ records: [], total: 0 })
    commentsApi.listBookComments.mockResolvedValue({
      records: [
        { id: 1, userId: 7, authorName: '阿丽丝', content: '写得很棒', score: 5, mine: true },
        { id: 2, userId: 8, authorName: 'bob', content: '还不错', mine: false },
      ],
      total: 2,
    })
    commentsApi.addBookComment.mockResolvedValue({ id: 3 })
    commentsApi.deleteBookComment.mockResolvedValue(undefined)
  })

  it('展示评论列表与评分汇总，自己的评论带删除入口', async () => {
    const wrapper = mountDetail()
    await flushPromises()

    expect(wrapper.text()).toContain('写得很棒')
    expect(wrapper.text()).toContain('阿丽丝')
    expect(wrapper.text()).toContain('4.0')
    expect(wrapper.find('[data-delete-comment="1"]').exists()).toBe(true)
    expect(wrapper.find('[data-delete-comment="2"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('发表带评分的评论：调接口后刷新列表', async () => {
    const wrapper = mountDetail()
    await flushPromises()

    await wrapper.get('textarea[data-comment-input]').setValue('  值得一读  ')
    await wrapper.get('[data-score-value="5"]').trigger('click')
    await wrapper.get('[data-submit-comment]').trigger('click')
    await flushPromises()

    expect(commentsApi.addBookComment).toHaveBeenCalledWith(6, { content: '值得一读', score: 5 })
    expect(commentsApi.listBookComments).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('评论加载失败展示 InkError 而非空态，重试成功恢复列表', async () => {
    commentsApi.listBookComments.mockRejectedValueOnce(new Error('评论接口异常'))
    const wrapper = mountDetail()
    await flushPromises()

    expect(wrapper.text()).toContain('评论加载失败')
    expect(wrapper.text()).not.toContain('还没有评论')

    commentsApi.listBookComments.mockResolvedValue({
      records: [{ id: 9, userId: 7, authorName: '阿丽丝', content: '重试后可见', score: 4, mine: true }],
      total: 1,
    })
    await wrapper.find('[data-ink-error] button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('重试后可见')
    wrapper.unmount()
  })

  it('空评论不调接口并提示', async () => {
    const wrapper = mountDetail()
    await flushPromises()

    await wrapper.get('[data-submit-comment]').trigger('click')
    await flushPromises()

    expect(commentsApi.addBookComment).not.toHaveBeenCalled()
    expect(toast.warning).toHaveBeenCalledWith('请先写几句评论')
    wrapper.unmount()
  })

  it('作者名可点击跳转作者公开主页', async () => {
    booksApi.getBookInfo.mockResolvedValue({
      id: 6,
      bookName: '雾港夜行',
      authorName: '执墨君',
      authorId: 5,
      score: 0,
      commentCount: 0,
    })
    const wrapper = mountDetail()
    await flushPromises()

    const link = wrapper.find('[data-author-public-link]')
    expect(link.exists()).toBe(true)
    expect(link.attributes('href')).toContain('/author/5')
    wrapper.unmount()
  })

  it('删除自己的评论调接口并刷新列表', async () => {
    const wrapper = mountDetail()
    await flushPromises()

    await wrapper.get('[data-delete-comment="1"]').trigger('click')
    await flushPromises()

    expect(commentsApi.deleteBookComment).toHaveBeenCalledExactlyOnceWith(1)
    expect(commentsApi.listBookComments).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('无评分时评分汇总显示「暂无评分」且评论数仍可见', async () => {
    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 0, commentCount: 2,
    })
    const wrapper = mountDetail()
    await flushPromises()
    expect(wrapper.text()).toContain('暂无评分')
    expect(wrapper.text()).toContain('共 2 条评论')
    wrapper.unmount()
  })

  it('非作者不显示参与创作与整书创作入口，作者本人可见', async () => {
    // 可见性以后端下发的 owned 标记为准（前端 authorId 从未被填充，不能作依据）
    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 8, commentCount: 2, owned: false,
    })
    const visitor = mountDetail()
    await flushPromises()
    expect(visitor.find('a[href="/creator/6"]').exists()).toBe(false)
    expect(visitor.find('a[href="/creation/6"]').exists()).toBe(false)
    visitor.unmount()

    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 8, commentCount: 2, owned: true,
    })
    const owner = mountDetail()
    await flushPromises()
    expect(owner.find('a[href="/creator/6"]').exists()).toBe(true)
    expect(owner.find('a[href="/creation/6"]').exists()).toBe(true)
    owner.unmount()
  })

  it('后端标记 owned 时即使本地无 authorId 也展示导出区', async () => {
    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 8, commentCount: 2, owned: true,
    })
    const wrapper = mountDetail()
    await flushPromises()

    expect(wrapper.find('[data-export-published-txt]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('owned 为 false 时不展示导出区', async () => {
    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 8, commentCount: 2, owned: false,
    })
    const wrapper = mountDetail()
    await flushPromises()

    expect(wrapper.find('[data-export-published-txt]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('元信息展示章节数与最近更新时间', async () => {
    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 8, commentCount: 2,
      lastChapterUpdateTime: '2026-12-02T03:35:36.281+00:00',
    })
    booksApi.pageChapters.mockResolvedValue({
      records: [
        { id: 61, chapterName: '第一章', wordCount: 100 },
        { id: 62, chapterName: '第二章', wordCount: 200 },
      ],
      total: 2,
    })
    const wrapper = mountDetail()
    await flushPromises()
    expect(wrapper.text()).toContain('2 章')
    expect(wrapper.text()).toContain('最近更新')
    expect(wrapper.text()).toContain('2026-12-02')
    wrapper.unmount()
  })

  it('作者可见草稿版 MD 导出且调用正确参数', async () => {
    booksApi.getBookInfo.mockResolvedValue({
      id: 6, bookName: '雾港夜行', authorName: '执墨君', authorId: 5, score: 8, commentCount: 2, owned: true,
    })
    booksApi.exportBook.mockResolvedValue(new Blob(['正文'], { type: 'text/markdown;charset=utf-8' }))
    const wrapper = mountDetail()
    await flushPromises()

    await wrapper.get('[data-export-draft-md]').trigger('click')
    await flushPromises()

    expect(booksApi.exportBook).toHaveBeenCalledExactlyOnceWith(6, 'md', 'draft')
    wrapper.unmount()
  })

  it('游客看不到评论表单与加入书架，改为登录引导', async () => {
    authStore.isLoggedIn = false
    const wrapper = mountDetail()
    await flushPromises()

    expect(wrapper.find('textarea[data-comment-input]').exists()).toBe(false)
    expect(wrapper.findAll('button').some((b) => b.text().includes('加入书架'))).toBe(false)
    expect(wrapper.find('a[href^="/login"]').exists()).toBe(true)
    // 已发布内容与评论列表仍可读
    expect(wrapper.text()).toContain('雾港夜行')
    expect(wrapper.text()).toContain('写得很棒')
    wrapper.unmount()
  })

  it('点击加入书架成功后立即切换为已在书架并避免重复提交', async () => {
    shelfApi.addToBookshelf.mockResolvedValueOnce({})
    const wrapper = mountDetail()
    await flushPromises()

    const btn = wrapper.get('[data-join-shelf]')
    expect(btn.text()).toContain('加入书架')
    await btn.trigger('click')
    await flushPromises()

    expect(shelfApi.addToBookshelf).toHaveBeenCalledTimes(1)
    expect(btn.text()).toContain('已在书架')
    expect(btn.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })
})
