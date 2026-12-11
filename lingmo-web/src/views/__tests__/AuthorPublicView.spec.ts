import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const userApi = vi.hoisted(() => ({ getAuthorPublic: vi.fn() }))
const routerPush = vi.hoisted(() => vi.fn())
vi.mock('@/api/user', () => userApi)
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { authorId: '5' } }),
  useRouter: () => ({ push: routerPush }),
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import AuthorPublicView from '../AuthorPublicView.vue'

function mountView() {
  return mount(AuthorPublicView, {
    global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
  })
}

describe('AuthorPublicView · C3 作者公开主页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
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

    await wrapper.findAll('button').find((b) => b.text().includes('雾港夜行'))!.trigger('click')
    expect(routerPush).toHaveBeenCalledWith('/book/6')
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
})
