import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const replaceMock = vi.fn()
const isAuthenticatedMock = vi.fn(() => false)

vi.mock('vue-router', () => ({
  useRouter: () => ({ replace: replaceMock, push: vi.fn() }),
}))

vi.mock('@/utils/token', () => ({
  isAuthenticated: () => isAuthenticatedMock(),
}))

import WelcomeView from '../WelcomeView.vue'
import { APP_THEME_STORAGE_KEY } from '@/composables/useAppTheme'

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

describe('WelcomeView · Mira 风格落地页与交互式创作舞台', () => {
  beforeEach(() => {
    localStorage.clear()
    delete document.documentElement.dataset.theme
    replaceMock.mockClear()
    isAuthenticatedMock.mockReturnValue(false)
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('已登录用户挂载时重定向到 /workbench', async () => {
    isAuthenticatedMock.mockReturnValue(true)
    const wrapper = mountWelcome()
    await flushPromises()
    expect(replaceMock).toHaveBeenCalledWith('/workbench')
    wrapper.unmount()
  })

  it('渲染顶栏导航链接、编辑风 Hero 标题与交互式创作舞台', async () => {
    const wrapper = mountWelcome()
    await flushPromises()

    expect(wrapper.find('header a[href="/discover"]').exists()).toBe(true)
    expect(wrapper.find('header a[href="/login"]').exists()).toBe(true)
    expect(wrapper.find('header a[href="/register"]').exists()).toBe(true)
    expect(wrapper.find('header a[href="#stage"]').exists()).toBe(true)
    expect(wrapper.find('header a[href="#compare"]').exists()).toBe(true)
    expect(wrapper.find('header [data-theme-trigger]').exists()).toBe(true)

    // 禁止出现 <a><button> 嵌套交互元素
    expect(wrapper.findAll('a button')).toHaveLength(0)

    // 顶栏「开始创作」降级为描边次按钮，首屏仅 Hero「免费开始创作」为实心主按钮
    const headerRegisterLink = wrapper.get('header a[href="/register"]')
    expect(headerRegisterLink.classes()).not.toContain('bg-ink-indigo')
    const heroRegisterLink = wrapper.get('main a[href="/register"]')
    expect(heroRegisterLink.text()).toContain('免费开始创作')
    expect(heroRegisterLink.classes()).toContain('bg-ink-indigo')
    expect(
      wrapper.findAll('header a, main section:first-of-type a').filter((el) => el.classes().includes('bg-ink-indigo')),
    ).toHaveLength(1)

    // 主题菜单项不得携带无效的 aria-checked，且当前主题以 sr-only 文本标记
    await wrapper.get('header [data-theme-trigger]').trigger('keydown', { key: 'Enter' })
    await flushPromises()
    const themeMenuItems = Array.from(document.body.querySelectorAll('[role="menuitem"]'))
    expect(themeMenuItems.length).toBe(3)
    for (const item of themeMenuItems) {
      expect(item.hasAttribute('aria-checked')).toBe(false)
    }
    const activeThemeItem = themeMenuItems.find((item) => item.getAttribute('data-theme-option') === 'paper')
    expect(activeThemeItem?.textContent).toContain('（当前）')

    const h1 = wrapper.find('h1')
    expect(h1.exists()).toBe(true)
    expect(h1.text()).toContain('落一笔，成一章')
    expect(h1.text()).toContain('让多智能体陪你把长篇写到底')

    expect(wrapper.find('#stage').exists()).toBe(true)
    expect(wrapper.find('[data-stage-prev]').exists()).toBe(true)
    expect(wrapper.find('[data-stage-next]').exists()).toBe(true)
    expect(wrapper.find('#stage a[href="/register"]').text()).toContain('进入创作台亲手试一试')

    // 底部导航链接齐全
    expect(wrapper.find('footer a[href="/discover"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/ranking"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/login"]').exists()).toBe(true)
    expect(wrapper.find('footer a[href="/register"]').exists()).toBe(true)

    // 未登录不跳转
    expect(replaceMock).not.toHaveBeenCalled()
    expect(localStorage.getItem(APP_THEME_STORAGE_KEY)).toBeNull()
    wrapper.unmount()
  })

  it('创作舞台支持前后箭头循环切换与页签直达四个场景', async () => {
    const wrapper = mountWelcome()
    await flushPromises()

    const stage = wrapper.find('[data-active-scene]')
    expect(stage.attributes('data-active-scene')).toBe('copilot')

    const nextBtn = wrapper.find('[data-stage-next]')
    const prevBtn = wrapper.find('[data-stage-prev]')

    // 向后循环：copilot -> notes -> wholebook -> canon -> copilot
    await nextBtn.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('notes')

    await nextBtn.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('wholebook')

    await nextBtn.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('canon')

    await nextBtn.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('copilot')

    // 向前循环回绕：copilot -> canon -> wholebook
    await prevBtn.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('canon')

    await prevBtn.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('wholebook')

    // 直接点击 TabsTrigger 切换到指定场景
    const triggers = wrapper.findAll('[role="tab"]')
    expect(triggers).toHaveLength(4)
    expect(triggers.map((t) => t.text().trim())).toEqual([
      '单章共笔',
      '纸边朱批',
      '整书导演',
      '知识库与人物谱',
    ])

    await triggers[1]!.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('notes')

    await triggers[3]!.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('canon')

    wrapper.unmount()
  })

  it('渲染双列对比矩阵（灵墨共笔平台高亮列 + 五项核心对比维度）', async () => {
    const wrapper = mountWelcome()
    await flushPromises()

    const matrix = wrapper.find('[data-comparison-matrix]')
    expect(matrix.exists()).toBe(true)
    expect(matrix.text()).toContain('普通单次对话 AI')
    expect(matrix.text()).toContain('灵墨共笔平台')

    const highlightedHeader = matrix.find('[data-matrix-highlight]')
    expect(highlightedHeader.exists()).toBe(true)
    expect(highlightedHeader.text()).toContain('灵墨共笔平台')

    const rows = matrix.findAll('tbody tr')
    expect(rows).toHaveLength(5)
    const rowText = rows.map((r) => r.text())
    expect(rowText[0]).toContain('长篇记忆与设定一致性')
    expect(rowText[1]).toContain('修改控制权')
    expect(rowText[2]).toContain('整书节奏与跨章冲突')
    expect(rowText[3]).toContain('流式实时协作')
    expect(rowText[4]).toContain('成书发布与读者书架')

    wrapper.unmount()
  })
})
