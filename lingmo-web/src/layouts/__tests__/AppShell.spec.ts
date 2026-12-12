import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

vi.mock('@/api/user', () => ({
  getMyProfile: vi.fn().mockResolvedValue({ nickName: 'qa1112y', username: 'qa1112y' }),
}))

const notificationApi = vi.hoisted(() => ({
  getUnreadNotificationCount: vi.fn(),
  listNotifications: vi.fn(),
  markNotificationRead: vi.fn(),
  markAllNotificationsRead: vi.fn(),
}))
vi.mock('@/api/notifications', () => notificationApi)

vi.mock('@/composables/useAuth', () => ({
  useAuth: () => ({
    store: { isLoggedIn: true, userId: 26 },
    logout: vi.fn(),
    login: vi.fn(),
    register: vi.fn(),
  }),
}))

import AppShell from '../AppShell.vue'

function memoryRouter() {
  const stub = { template: '<div />' }
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: stub },
      { path: '/workbench', component: stub },
      { path: '/bookshelf', component: stub },
      { path: '/discover', component: stub },
      { path: '/ranking', component: stub },
      { path: '/knowledgeBaseList', component: stub },
      { path: '/profile', component: stub },
      { path: '/login', component: stub },
      { path: '/creation/:id', component: stub },
    ],
  })
}

describe('AppShell · 主导航完整性', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    notificationApi.getUnreadNotificationCount.mockResolvedValue({ count: 0 })
    notificationApi.listNotifications.mockResolvedValue([])
    notificationApi.markNotificationRead.mockResolvedValue(true)
    notificationApi.markAllNotificationsRead.mockResolvedValue(0)
  })

  it('主导航包含排行入口（/ranking 不再是孤儿路由）', async () => {
    const router = memoryRouter()
    await router.push('/workbench')
    await router.isReady()
    const wrapper = mount(AppShell, {
      global: {
        plugins: [router],
        stubs: {
          DropdownMenu: { template: '<div><slot name="trigger" /><slot /></div>' },
          DropdownItem: true,
        },
      },
    })
    await flushPromises()
    const navLinks = wrapper.findAll('nav[aria-label="主导航"] a')
    const byHref = new Map(navLinks.map((a) => [a.attributes('href'), a.text()]))
    expect(byHref.get('/ranking')).toContain('排行')
    expect(byHref.get('/workbench')).toContain('创作工作台')
    expect(byHref.get('/discover')).toContain('发现')
    wrapper.unmount()
  })

  it('在工作台不重复显示「开始创作」、在发现页不重复显示顶栏搜索（T17 降噪）', async () => {
    const router = memoryRouter()
    await router.push('/workbench')
    await router.isReady()
    const wrapper = mount(AppShell, {
      global: {
        plugins: [router],
        stubs: {
          DropdownMenu: { template: '<div><slot name="trigger" /><slot /></div>' },
          DropdownItem: true,
        },
      },
    })
    await flushPromises()
    expect(wrapper.findAll('button').some((b) => b.text().includes('开始创作'))).toBe(false)
    expect(wrapper.find('input[data-shell-search]').exists()).toBe(true)
    // T19：搜索框带 ⌘K 命令面板提示
    expect(wrapper.text()).toContain('⌘K')

    await router.push('/discover')
    await flushPromises()
    expect(wrapper.find('input[data-shell-search]').exists()).toBe(false)
    expect(wrapper.findAll('button').some((b) => b.text().includes('开始创作'))).toBe(true)
    wrapper.unmount()
  })

  it('移动端底部导航包含与桌面相同的五项入口（小屏不再无处可去）', async () => {
    const router = memoryRouter()
    await router.push('/discover')
    await router.isReady()
    const wrapper = mount(AppShell, {
      global: {
        plugins: [router],
        stubs: {
          DropdownMenu: { template: '<div><slot name="trigger" /><slot /></div>' },
          DropdownItem: true,
        },
      },
    })
    await flushPromises()
    const bottomNav = wrapper.find('nav[aria-label="移动端主导航"]')
    expect(bottomNav.exists()).toBe(true)
    expect(bottomNav.classes()).toContain('sm:hidden')
    const hrefs = bottomNav.findAll('a').map((a) => a.attributes('href'))
    expect(hrefs).toEqual(['/workbench', '/bookshelf', '/discover', '/ranking', '/knowledgeBaseList'])
    wrapper.unmount()
  })

  it('移动端搜索可展开并提交到发现页（带关键词）', async () => {
    const router = memoryRouter()
    await router.push('/workbench')
    await router.isReady()
    const wrapper = mount(AppShell, {
      global: {
        plugins: [router],
        stubs: {
          DropdownMenu: { template: '<div><slot name="trigger" /><slot /></div>' },
          DropdownItem: true,
        },
      },
    })
    await flushPromises()
    await wrapper.get('button[aria-label="搜索"]').trigger('click')
    const input = wrapper.get('[data-mobile-search]')
    await input.setValue('雾港')
    await wrapper.get('form[data-mobile-search-form]').trigger('submit')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/discover')
    expect(router.currentRoute.value.query.keyword).toBe('雾港')
    wrapper.unmount()
  })

  it('铃铛显示未读数，点击未读通知标记已读并跳转其链接', async () => {
    notificationApi.getUnreadNotificationCount.mockResolvedValue({ count: 3 })
    notificationApi.listNotifications.mockResolvedValue([
      { id: 11, type: 'AUTHOR_QUESTION', title: '导演需要你的答复', content: '主角动机如何处理？', link: '/creation/6', isRead: 0, createTime: '2026-12-12T10:00:00' },
    ])
    const router = memoryRouter()
    await router.push('/workbench')
    await router.isReady()
    const wrapper = mount(AppShell, {
      global: {
        plugins: [router],
        stubs: {
          DropdownMenu: { template: '<div><slot name="trigger" /><slot /></div>' },
          DropdownItem: true,
        },
      },
    })
    await flushPromises()

    const bell = wrapper.get('button[aria-label="通知"]')
    expect(bell.text()).toContain('3')

    // 打开面板走 watch 加载列表（DropdownMenu 已被桩接管，无法真点开）
    ;(wrapper.vm as unknown as { bellOpen: boolean }).bellOpen = true
    await flushPromises()
    await wrapper.get('[data-notification-id="11"]').trigger('click')
    await flushPromises()

    expect(notificationApi.markNotificationRead).toHaveBeenCalledWith(11)
    expect(router.currentRoute.value.path).toBe('/creation/6')
    wrapper.unmount()
  })
})
