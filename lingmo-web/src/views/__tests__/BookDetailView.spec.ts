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
vi.mock('@/composables/useAuth', () => ({
  useAuth: () => ({ store: { isLoggedIn: true, userId: 7, authorId: null }, logout: vi.fn() }),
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
})
