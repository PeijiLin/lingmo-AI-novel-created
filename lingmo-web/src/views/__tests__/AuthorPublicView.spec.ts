import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const userApi = vi.hoisted(() => ({
  getAuthorPublic: vi.fn(),
  followAuthor: vi.fn(),
  unfollowAuthor: vi.fn(),
  getAuthorFollowStatus: vi.fn(),
}))
const authStore = vi.hoisted(() => ({ isLoggedIn: true, userId: 7 }))
const routerPush = vi.hoisted(() => vi.fn())
vi.mock('@/api/user', () => userApi)
vi.mock('@/composables/useAuth', () => ({
  useAuth: () => ({ store: authStore, logout: vi.fn(), login: vi.fn(), register: vi.fn() }),
}))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { authorId: '5' } }),
  useRouter: () => ({ push: routerPush }),
  RouterLink: {
    props: ['to'],
    template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
  },
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import AuthorPublicView from '../AuthorPublicView.vue'

function mountView() {
  return mount(AuthorPublicView, {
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

describe('AuthorPublicView · C3 作者公开主页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    authStore.userId = 7
    userApi.getAuthorFollowStatus.mockResolvedValue({ following: false, followerCount: 3 })
    userApi.followAuthor.mockResolvedValue({ following: true, followerCount: 4 })
    userApi.unfollowAuthor.mockResolvedValue({ following: false, followerCount: 2 })
  })

  it('展示笔名、方向与已发布作品，点击跳详情', async () => {
    userApi.getAuthorPublic.mockResolvedValue({
      authorId: 5,
      penName: '执墨君',
      workDirection: '男频',
      books: [{ id: 6, bookName: '雾港夜行', authorName: '执墨君' }],
    })
    const wrapper = mountView()
    await flushPromises()

    expect(userApi.getAuthorPublic).toHaveBeenCalledWith(5)
    expect(wrapper.text()).toContain('执墨君')
    expect(wrapper.text()).toContain('男频')
    expect(wrapper.text()).toContain('雾港夜行')

    // 书卡主体为链接：href 直达详情（旧 @open 回调断言改为链接断言）
    expect(wrapper.find('a[href="/book/6"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('作者不存在时展示未找到状态', async () => {
    userApi.getAuthorPublic.mockRejectedValue(new Error('作者不存在'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('作者不存在或尚未公开发表作品')
    wrapper.unmount()
  })

  it('尚无公开作品时展示空态', async () => {
    userApi.getAuthorPublic.mockResolvedValue({
      authorId: 5,
      penName: '执墨君',
      workDirection: '女频',
      books: [],
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('暂无公开作品')
    wrapper.unmount()
  })

  it('展示作品数/总字数/总阅读/粉丝数统计条', async () => {
    userApi.getAuthorPublic.mockResolvedValue({
      authorId: 5,
      userId: 99,
      penName: '执墨君',
      workDirection: '男频',
      totalWordCount: 12000,
      totalVisits: 3456,
      followerCount: 3,
      books: [{ id: 6, bookName: '雾港夜行', authorName: '执墨君', wordCount: 8000, visitCount: 2000 }],
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('1 部作品')
    expect(wrapper.text()).toContain('1.2万字')
    expect(wrapper.text()).toContain('3456')
    expect(wrapper.text()).toContain('3 位关注者')
    wrapper.unmount()
  })

  it('访客点关注后按钮变已关注且粉丝数加一', async () => {
    userApi.getAuthorPublic.mockResolvedValue({
      authorId: 5, userId: 99, penName: '执墨君', workDirection: '男频',
      totalWordCount: 100, totalVisits: 10, followerCount: 3,
      books: [{ id: 6, bookName: '雾港夜行', authorName: '执墨君' }],
    })
    const wrapper = mountView()
    await flushPromises()

    const followBtn = wrapper.findAll('button').find((b) => b.text().trim() === '关注')
    expect(followBtn).toBeTruthy()
    await followBtn!.trigger('click')
    await flushPromises()

    expect(userApi.followAuthor).toHaveBeenCalledWith(5)
    expect(wrapper.text()).toContain('已关注')
    expect(wrapper.text()).toContain('4 位关注者')
    wrapper.unmount()
  })

  it('访问自己的主页不显示关注按钮', async () => {
    userApi.getAuthorPublic.mockResolvedValue({
      authorId: 5, userId: 7, penName: '执墨君', workDirection: '男频', books: [],
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').some((b) => b.text().trim() === '关注')).toBe(false)
    wrapper.unmount()
  })
})
