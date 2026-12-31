import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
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

const DropdownMenuStub = defineComponent({
  name: 'DropdownMenu',
  props: { open: Boolean, align: String },
  emits: ['update:open'],
  setup(_, { slots }) {
    return () => h('div', [slots.trigger?.(), slots.default?.()])
  },
})

const DropdownItemStub = defineComponent({
  name: 'DropdownItem',
  emits: ['select'],
  setup(_, { slots, emit }) {
    return () => h('button', { type: 'button', role: 'menuitem', onClick: (e: Event) => emit('select', e) }, slots.default?.())
  },
})

describe('AppShell · 主导航完整性', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    delete document.documentElement.dataset.theme
    notificationApi.getUnreadNotificationCount.mockResolvedValue({ count: 0 })
    notificationApi.listNotifications.mockResolvedValue([])
    notificationApi.markNotificationRead.mockResolvedValue(true)
    notificationApi.markAllNotificationsRead.mockResolvedValue(0)
  })

  it('主导航统一为五项液态玻璃胶囊（首页/创作/书架/发现/知识库），排行归入发现高亮', async () => {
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
    const header = wrapper.get('header')
    expect(header.classes()).toContain('h-16')
    expect(header.classes()).toContain('liquid-glass-bar')
    expect(header.find('.lg\\:grid-cols-\\[1fr_auto_1fr\\]').exists()).toBe(true)

    const nav = wrapper.get('nav[aria-label="主导航"][data-liquid-glass-nav]')
    const navLinks = nav.findAll('a')
    const byHref = new Map(navLinks.map((a) => [a.attributes('href'), a.text()]))
    expect(Array.from(byHref.keys())).toEqual([
      '/',
      '/workbench',
      '/bookshelf',
      '/discover',
      '/knowledgeBaseList',
    ])
    expect(byHref.get('/')).toContain('首页')
    expect(byHref.get('/workbench')).toContain('创作')
    expect(byHref.get('/bookshelf')).toContain('书架')
    expect(byHref.get('/discover')).toContain('发现')
    expect(byHref.get('/knowledgeBaseList')).toContain('知识库')
    expect(nav.get('a[aria-current="page"]').attributes('href')).toBe('/workbench')

    // /ranking 仍可直达且归属「发现」高亮
    await router.push('/ranking')
    await flushPromises()
    expect(nav.get('a[aria-current="page"]').attributes('href')).toBe('/discover')

    // / 高亮「首页」
    await router.push('/')
    await flushPromises()
    expect(nav.get('a[aria-current="page"]').attributes('href')).toBe('/')

    // 品牌标识统一指回首页 /，且不带副标题以便与 WelcomeView 等宽对齐
    const brand = wrapper.get('a[aria-label="灵墨 首页"]')
    expect(brand.attributes('href')).toBe('/')
    expect(brand.text()).not.toContain('AI 小说创作平台')

    // 顶区渲染主题随动环境光晕
    expect(wrapper.find('.portal-ambient-aura').exists()).toBe(true)
    wrapper.unmount()
  })

  it('顶栏不再重复「开始创作」，<xl 搜索收成图标展开；发现页隐藏顶栏搜索', async () => {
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
    const shellSearchInput = wrapper.get('input[data-shell-search]')
    expect(shellSearchInput.classes()).toContain('liquid-glass-control')
    expect(shellSearchInput.classes()).toContain('focus-visible:outline-solid')
    expect(shellSearchInput.element.closest('form')?.classList.contains('xl:block')).toBe(true)
    // T19：搜索框带 ⌘K 命令面板提示
    expect(wrapper.text()).toContain('⌘K')
    // <xl 搜索图标默认收起展开行
    const searchToggle = wrapper.get('button[aria-label="搜索"]')
    expect(searchToggle.classes()).toContain('xl:hidden')
    expect(searchToggle.classes()).toContain('liquid-glass-control')
    expect(searchToggle.classes()).toContain('focus-visible:outline-solid')
    expect(wrapper.find('[data-mobile-search-form]').exists()).toBe(false)

    await router.push('/discover')
    await flushPromises()
    expect(wrapper.find('input[data-shell-search]').exists()).toBe(false)
    expect(wrapper.find('button[aria-label="搜索"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('移动端底部导航包含五项入口（含「我的」）', async () => {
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
    const desktopNavWrapper = wrapper.get('nav[aria-label="主导航"][data-liquid-glass-nav]').element.parentElement!
    expect(desktopNavWrapper.classList.contains('md:flex')).toBe(true)
    const bottomNav = wrapper.find('nav[aria-label="移动端主导航"]')
    expect(bottomNav.exists()).toBe(true)
    expect(bottomNav.classes()).toContain('md:hidden')
    expect(bottomNav.classes()).not.toContain('sm:hidden')
    const main = wrapper.get('main')
    expect(main.classes()).toContain('md:pb-8')
    expect(main.classes()).not.toContain('sm:pb-8')
    const hrefs = bottomNav.findAll('a').map((a) => a.attributes('href'))
    expect(hrefs).toEqual(['/workbench', '/bookshelf', '/discover', '/knowledgeBaseList', '/profile'])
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
    const mobileSearchForm = wrapper.get('form[data-mobile-search-form]')
    const drawer = mobileSearchForm.element.parentElement!
    // 窄屏搜索抽屉必须位于 <header> 外部（兄弟节点），避免嵌套 backdrop-filter 导致毛玻璃失效
    expect(wrapper.get('header').element.contains(drawer)).toBe(false)
    expect(drawer.classList.contains('liquid-glass-bar')).toBe(true)
    expect(drawer.classList.contains('xl:hidden')).toBe(true)
    expect(drawer.parentElement?.classList.contains('sticky')).toBe(true)
    expect(drawer.parentElement?.classList.contains('top-0')).toBe(true)
    const input = wrapper.get('[data-mobile-search]')
    expect(input.classes()).toContain('focus-visible:outline-solid')
    await input.setValue('雾港')
    await mobileSearchForm.trigger('submit')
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

  it('顶栏渲染主题切换入口 [data-theme-trigger]，选择「夜墨」后切换全局 data-theme 为 night', async () => {
    const router = memoryRouter()
    await router.push('/workbench')
    await router.isReady()
    const wrapper = mount(AppShell, {
      global: {
        plugins: [router],
        stubs: {
          DropdownMenu: DropdownMenuStub,
          DropdownItem: DropdownItemStub,
        },
      },
    })
    await flushPromises()

    const trigger = wrapper.find('[data-theme-trigger]')
    expect(trigger.exists()).toBe(true)
    expect(trigger.classes()).toContain('liquid-glass-control')
    expect(trigger.classes()).toContain('rounded-full')
    expect(trigger.classes()).toContain('focus-visible:outline-solid')
    await trigger.trigger('click')
    expect(wrapper.get('button[aria-label="通知"]').classes()).toContain('focus-visible:outline-solid')
    expect(wrapper.get('button[aria-label="用户菜单"]').classes()).toContain('focus-visible:outline-solid')

    const themeItems = wrapper.findAll('[data-theme-option]')
    expect(themeItems.length).toBe(3)
    for (const item of themeItems) {
      expect(item.attributes('aria-checked')).toBeUndefined()
    }

    const nightItem = themeItems.find((btn) => btn.text().includes('夜墨'))
    expect(nightItem).toBeDefined()
    await nightItem!.trigger('click')
    await flushPromises()

    expect(document.documentElement.dataset.theme).toBe('night')
    expect(nightItem!.text()).toContain('（当前）')
    wrapper.unmount()
  })
})
