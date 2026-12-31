import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

const replaceMock = vi.fn()
const isAuthenticatedMock = vi.fn(() => false)
const getMyProfileMock = vi.fn()
const getUnreadNotificationCountMock = vi.fn()
const useAuthMock = vi.fn()

vi.mock('vue-router', () => ({
  useRouter: () => ({ replace: replaceMock, push: vi.fn() }),
  RouterLink: defineComponent({
    name: 'RouterLink',
    props: { to: { type: [String, Object], required: true } },
    setup(props, { slots, attrs }) {
      return () =>
        h(
          'a',
          {
            ...attrs,
            href: typeof props.to === 'string' ? props.to : (props.to as { path?: string }).path,
          },
          slots.default?.(),
        )
    },
  }),
}))

vi.mock('@/api/user', () => ({
  getMyProfile: (...args: unknown[]) => getMyProfileMock(...args),
}))

vi.mock('@/api/notifications', () => ({
  getUnreadNotificationCount: (...args: unknown[]) => getUnreadNotificationCountMock(...args),
}))

vi.mock('@/composables/useAuth', () => ({
  useAuth: (...args: unknown[]) => useAuthMock(...args),
}))

vi.mock('@/utils/token', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/utils/token')>()
  return {
    ...actual,
    isAuthenticated: () => isAuthenticatedMock(),
  }
})

import WelcomeView from '../WelcomeView.vue'
import { APP_THEME_STORAGE_KEY } from '@/composables/useAppTheme'
import { AUTH_EXPIRED_EVENT } from '@/utils/http'

function mountWelcome() {
  return mount(WelcomeView, {
    attachTo: document.body,
    global: {
      stubs: {
        RouterLink: {
          props: ['to'],
          template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
        },
      },
    },
  })
}

describe('WelcomeView · 双态项目展示首页与动态舞台', () => {
  beforeEach(() => {
    localStorage.clear()
    delete document.documentElement.dataset.theme
    delete document.documentElement.dataset.motion
    replaceMock.mockClear()
    getMyProfileMock.mockClear()
    getUnreadNotificationCountMock.mockClear()
    useAuthMock.mockClear()
    isAuthenticatedMock.mockReturnValue(false)
  })

  afterEach(() => {
    document.body.innerHTML = ''
    vi.restoreAllMocks()
  })

  it('已登录用户停留在 /，展示完整登录态门户入口与单一主按钮', async () => {
    isAuthenticatedMock.mockReturnValue(true)
    const wrapper = mountWelcome()
    await flushPromises()

    // 解除旧版重定向逻辑与零认证接口请求
    expect(replaceMock).not.toHaveBeenCalled()
    expect(getMyProfileMock).not.toHaveBeenCalled()
    expect(getUnreadNotificationCountMock).not.toHaveBeenCalled()
    expect(useAuthMock).not.toHaveBeenCalled()

    // 顶栏与 AppShell 采用一致的液态玻璃结构及五项胶囊导航
    const header = wrapper.get('header')
    expect(header.classes()).toContain('h-16')
    expect(header.classes()).toContain('liquid-glass-bar')
    expect(header.find('.lg\\:grid-cols-\\[1fr_auto_1fr\\]').exists()).toBe(true)

    const nav = wrapper.get('nav[aria-label="主导航"][data-liquid-glass-nav]')
    expect(nav.findAll('a').map((a) => a.attributes('href'))).toEqual([
      '/',
      '/workbench',
      '/bookshelf',
      '/discover',
      '/knowledgeBaseList',
    ])
    expect(nav.get('a[aria-current="page"]').attributes('href')).toBe('/')
    expect(wrapper.find('header [data-theme-trigger]').exists()).toBe(true)
    expect(wrapper.find('header a[href="/login"]').exists()).toBe(false)
    expect(wrapper.find('header a[href="/register"]').exists()).toBe(false)
    expect(wrapper.findAll('a button')).toHaveLength(0)

    const headerCtas = wrapper
      .findAll('header a[href="/workbench"]')
      .filter((el) => el.classes().includes('border'))
    expect(headerCtas).toHaveLength(1)
    expect(headerCtas[0]!.classes()).toContain('liquid-glass-control')
    expect(headerCtas[0]!.classes()).toContain('rounded-full')
    expect(headerCtas[0]!.classes()).toContain('focus-visible:outline-2')
    expect(headerCtas[0]!.classes()).not.toContain('focus-visible:outline-none')
    expect(headerCtas[0]!.classes()).not.toContain('bg-ink-indigo')
    expect(headerCtas[0]!.text()).toContain('工作台')
    expect(headerCtas[0]!.text()).toContain('进入创作台')

    // 首屏（header + Hero）严格仅有 1 个实心 bg-ink-indigo 主按钮
    const heroPrimary = wrapper.get('main section:first-of-type a[href="/workbench"]')
    expect(heroPrimary.text()).toContain('进入创作工作台')
    expect(heroPrimary.classes()).toContain('bg-ink-indigo')
    expect(
      wrapper
        .findAll('header a, main section:first-of-type a')
        .filter((el) => el.classes().includes('bg-ink-indigo')),
    ).toHaveLength(1)
    expect(wrapper.find('main section:first-of-type a[href="/discover"]').text()).toContain(
      '去发现好书',
    )

    // 舞台底栏与收尾 CTA 同步分流到 /workbench
    expect(wrapper.find('#stage a[href="/workbench"]').exists()).toBe(true)
    expect(wrapper.find('#stage a[href="/register"]').exists()).toBe(false)
    expect(wrapper.find('[data-closing-cta] a[href="/workbench"]').exists()).toBe(true)

    // 页脚完整暴露 5 个登录态门户入口
    expect(wrapper.find('footer a[href="/workbench"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/bookshelf"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/discover"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/knowledgeBaseList"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/profile"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/login"]').exists()).toBe(false)
    expect(wrapper.find('footer a[href="/register"]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('会话过期（AUTH_EXPIRED_EVENT）、跨标签注销（storage）与焦点回归（focus）后响应回落为访客态，并清理监听', async () => {
    const removeSpy = vi.spyOn(window, 'removeEventListener')

    // 场景 A：AUTH_EXPIRED_EVENT
    isAuthenticatedMock.mockReturnValue(true)
    const wrapperA = mountWelcome()
    await flushPromises()
    expect(wrapperA.find('header a[href="/login"]').exists()).toBe(false)

    isAuthenticatedMock.mockReturnValue(false)
    window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))
    await flushPromises()

    expect(wrapperA.find('nav[aria-label="页面导航"][data-liquid-glass-nav]').exists()).toBe(true)
    expect(wrapperA.find('header a[href="/login"]').exists()).toBe(true)
    expect(wrapperA.find('header a[href="/register"]').exists()).toBe(true)
    expect(wrapperA.find('main section:first-of-type a[href="/register"]').text()).toContain(
      '免费开始创作',
    )
    expect(wrapperA.find('#stage a[href="/register"]').exists()).toBe(true)
    expect(wrapperA.find('footer a[href="/login"]').exists()).toBe(true)
    expect(wrapperA.find('footer a[href="/register"]').exists()).toBe(true)
    expect(wrapperA.find('footer a[href="/workbench"]').exists()).toBe(false)

    wrapperA.unmount()
    const removedEvents = removeSpy.mock.calls.map((call) => call[0])
    expect(removedEvents).toContain(AUTH_EXPIRED_EVENT)
    expect(removedEvents).toContain('storage')
    expect(removedEvents).toContain('focus')
    expect(removedEvents).toContain('scroll')

    // 场景 B：跨标签 storage 事件
    isAuthenticatedMock.mockReturnValue(true)
    const wrapperB = mountWelcome()
    await flushPromises()
    expect(wrapperB.find('header a[href="/register"]').exists()).toBe(false)

    isAuthenticatedMock.mockReturnValue(false)
    window.dispatchEvent(new Event('storage'))
    await flushPromises()
    expect(wrapperB.find('header a[href="/register"]').exists()).toBe(true)
    expect(wrapperB.find('main section:first-of-type a[href="/register"]').exists()).toBe(true)
    wrapperB.unmount()

    // 场景 C：window focus 事件
    isAuthenticatedMock.mockReturnValue(true)
    const wrapperC = mountWelcome()
    await flushPromises()
    expect(wrapperC.find('header a[href="/login"]').exists()).toBe(false)

    isAuthenticatedMock.mockReturnValue(false)
    window.dispatchEvent(new Event('focus'))
    await flushPromises()
    expect(wrapperC.find('header a[href="/login"]').exists()).toBe(true)
    wrapperC.unmount()
  })

  it('访客态渲染顶栏液态玻璃胶囊导航、锚点激活与滚动联动、单一实心主按钮', async () => {
    const wrapper = mountWelcome()
    await flushPromises()

    const guestNav = wrapper.get('nav[aria-label="页面导航"][data-liquid-glass-nav]')
    const guestLinks = guestNav.findAll('a')
    expect(guestLinks.map((a) => a.attributes('href'))).toEqual([
      '#stage',
      '#architecture',
      '#capabilities',
      '/discover',
    ])
    expect(guestNav.get('a[aria-current="page"]').attributes('href')).toBe('#stage')

    // 点击锚点立即切换激活态
    await guestNav.get('a[href="#architecture"]').trigger('click')
    await flushPromises()
    expect(guestNav.get('a[aria-current="page"]').attributes('href')).toBe('#architecture')

    // 点击站内路由链接（如 Ctrl/Cmd+点击新标签打开逛逛书城）不得将 discover 留在当前页激活态
    await guestNav.get('a[href="/discover"]').trigger('click')
    await flushPromises()
    expect(guestNav.get('a[aria-current="page"]').attributes('href')).toBe('#architecture')

    // 滚动监听随可见章节更新激活态
    const stageEl = wrapper.get('#stage').element as HTMLElement
    const archEl = wrapper.get('#architecture').element as HTMLElement
    const capEl = wrapper.get('#capabilities').element as HTMLElement
    vi.spyOn(stageEl, 'getBoundingClientRect').mockReturnValue({
      top: -600,
      bottom: -100,
      height: 500,
      width: 1000,
      left: 0,
      right: 1000,
      x: 0,
      y: -600,
      toJSON: () => ({}),
    })
    vi.spyOn(archEl, 'getBoundingClientRect').mockReturnValue({
      top: -300,
      bottom: -10,
      height: 290,
      width: 1000,
      left: 0,
      right: 1000,
      x: 0,
      y: -300,
      toJSON: () => ({}),
    })
    vi.spyOn(capEl, 'getBoundingClientRect').mockReturnValue({
      top: 80,
      bottom: 600,
      height: 520,
      width: 1000,
      left: 0,
      right: 1000,
      x: 0,
      y: 80,
      toJSON: () => ({}),
    })
    window.dispatchEvent(new Event('scroll'))
    await flushPromises()
    expect(guestNav.get('a[aria-current="page"]').attributes('href')).toBe('#capabilities')

    expect(wrapper.find('header a[href="/login"]').exists()).toBe(true)
    expect(wrapper.find('header a[href="/register"]').exists()).toBe(true)
    expect(wrapper.find('header [data-theme-trigger]').exists()).toBe(true)
    expect(getMyProfileMock).not.toHaveBeenCalled()
    expect(getUnreadNotificationCountMock).not.toHaveBeenCalled()
    expect(useAuthMock).not.toHaveBeenCalled()

    // 禁止出现 <a><button> 嵌套交互元素
    expect(wrapper.findAll('a button')).toHaveLength(0)

    // 顶栏「开始创作」为液态玻璃描边次按钮，首屏仅 Hero「免费开始创作」为实心主按钮
    const headerRegisterLink = wrapper.get('header a[href="/register"]')
    expect(headerRegisterLink.classes()).toContain('liquid-glass-control')
    expect(headerRegisterLink.classes()).toContain('rounded-full')
    expect(headerRegisterLink.classes()).toContain('focus-visible:outline-2')
    expect(headerRegisterLink.classes()).not.toContain('focus-visible:outline-none')
    expect(headerRegisterLink.classes()).not.toContain('bg-ink-indigo')
    const heroRegisterLink = wrapper.get('main section:first-of-type a[href="/register"]')
    expect(heroRegisterLink.text()).toContain('免费开始创作')
    expect(heroRegisterLink.classes()).toContain('bg-ink-indigo')
    expect(
      wrapper
        .findAll('header a, main section:first-of-type a')
        .filter((el) => el.classes().includes('bg-ink-indigo')),
    ).toHaveLength(1)

    // 主题菜单项不得携带无效的 aria-checked，且当前主题以 sr-only 文本标记
    await wrapper.get('header [data-theme-trigger]').trigger('keydown', { key: 'Enter' })
    await flushPromises()
    const themeMenuItems = Array.from(document.body.querySelectorAll('[role="menuitem"]'))
    expect(themeMenuItems.length).toBe(3)
    for (const item of themeMenuItems) {
      expect(item.hasAttribute('aria-checked')).toBe(false)
    }
    const activeThemeItem = themeMenuItems.find(
      (item) => item.getAttribute('data-theme-option') === 'paper',
    )
    expect(activeThemeItem?.textContent).toContain('（当前）')

    const h1 = wrapper.find('h1')
    expect(h1.exists()).toBe(true)
    expect(h1.text()).toContain('落一笔，成一章')
    expect(h1.text()).toContain('让多智能体陪你把长篇写到底')

    // 3 枚技术亮点徽标
    const heroText = wrapper.get('main section:first-of-type').text()
    expect(heroText).toContain('Spring AI 多智能体')
    expect(heroText).toContain('pgvector RAG + Wiki 正典')
    expect(heroText).toContain('非破坏性纸边朱批')

    expect(wrapper.find('#stage a[href="/register"]').text()).toContain('进入创作台亲手试一试')

    // 底部访客导航链接齐全
    expect(wrapper.find('footer a[href="/discover"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/ranking"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/login"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/register"]').exists()).toBe(true)

    expect(replaceMock).not.toHaveBeenCalled()
    expect(localStorage.getItem(APP_THEME_STORAGE_KEY)).toBeNull()
    wrapper.unmount()
  })

  it('完整渲染并支持交互：四幕舞台、四档架构流、五卡 Bento 与三步旅程、对比矩阵、收尾 CTA', async () => {
    const wrapper = mountWelcome()
    await flushPromises()

    // 四幕交互式舞台（第 3 幕标签更新为「整书驾驶舱」）
    const stage = wrapper.find('#stage[data-active-scene]')
    expect(stage.exists()).toBe(true)
    expect(stage.attributes('data-active-scene')).toBe('copilot')

    await wrapper.find('[data-stage-next]').trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('notes')

    await wrapper.find('[data-stage-prev]').trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('copilot')

    const triggers = wrapper.findAll('#stage [role="tab"]')
    expect(triggers).toHaveLength(4)
    expect(triggers.map((t) => t.text().trim())).toEqual([
      '单章共笔',
      '纸边朱批',
      '整书驾驶舱',
      '知识库与人物谱',
    ])

    await triggers[2]!.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('wholebook')

    // 四档架构流
    const archSection = wrapper.find('#architecture [data-architecture-flow]')
    expect(archSection.exists()).toBe(true)
    expect(archSection.attributes('data-active-mode')).toBe('REFINED')
    expect(archSection.findAll('[data-arch-node]')).toHaveLength(5)
    await archSection.get('[data-arch-mode-fast]').trigger('click')
    expect(archSection.attributes('data-active-mode')).toBe('FAST')
    await archSection.get('[data-arch-mode-precise]').trigger('click')
    expect(archSection.attributes('data-active-mode')).toBe('PRECISE')

    // 五卡 Bento 墙 + 三步上手旅程
    const bentoSection = wrapper.find('#capabilities [data-feature-bento]')
    expect(bentoSection.exists()).toBe(true)
    expect(bentoSection.findAll('[data-bento-card]')).toHaveLength(5)
    expect(bentoSection.findAll('[data-onboarding-steps] > div')).toHaveLength(3)

    // 双列对比矩阵（5 行）
    const matrix = wrapper.find('#compare[data-comparison-matrix]')
    expect(matrix.exists()).toBe(true)
    expect(matrix.find('[data-matrix-highlight]').text()).toContain('灵墨共笔平台')
    const rows = matrix.findAll('tbody tr')
    expect(rows).toHaveLength(5)
    const rowText = rows.map((r) => r.text())
    expect(rowText[0]).toContain('长篇记忆与设定一致性')
    expect(rowText[1]).toContain('修改控制权')
    expect(rowText[2]).toContain('整书节奏与跨章冲突')
    expect(rowText[3]).toContain('流式实时协作')
    expect(rowText[4]).toContain('成书发布与读者书架')

    // 收尾 CTA 与页脚
    const closingCta = wrapper.find('[data-closing-cta]')
    expect(closingCta.exists()).toBe(true)
    expect(closingCta.find('a[href="/register"]').exists()).toBe(true)
    expect(wrapper.find('footer').exists()).toBe(true)

    wrapper.unmount()
  })
})
