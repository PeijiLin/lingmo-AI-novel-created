import { mount } from '@vue/test-utils'
import { Compass, Feather, Home } from 'lucide-vue-next'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import BookCover from '../BookCover.vue'
import LiquidGlassNav, { type LiquidGlassNavItem } from '../LiquidGlassNav.vue'

const RouterLinkStub = {
  name: 'RouterLink',
  props: ['to'],
  template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
}

const originalResizeObserver = globalThis.ResizeObserver

interface MockResizeObserverInstance {
  observe: ReturnType<typeof vi.fn>
  unobserve: ReturnType<typeof vi.fn>
  disconnect: ReturnType<typeof vi.fn>
  trigger: () => void
}

function installMockResizeObserver() {
  const instances: MockResizeObserverInstance[] = []
  class MockResizeObserver {
    observe = vi.fn()
    unobserve = vi.fn()
    disconnect = vi.fn()
    private callback: ResizeObserverCallback

    constructor(callback: ResizeObserverCallback) {
      this.callback = callback
      instances.push({
        observe: this.observe,
        unobserve: this.unobserve,
        disconnect: this.disconnect,
        trigger: () => this.callback([], this as unknown as ResizeObserver),
      })
    }
  }
  globalThis.ResizeObserver = MockResizeObserver as unknown as typeof ResizeObserver
  return instances
}

function mockElementMetrics(el: HTMLElement, left: number, width: number) {
  Object.defineProperty(el, 'offsetLeft', { configurable: true, get: () => left })
  Object.defineProperty(el, 'offsetWidth', { configurable: true, get: () => width })
}

const SAMPLE_ITEMS: ReadonlyArray<LiquidGlassNavItem> = [
  { key: 'home', label: '首页', to: '/', icon: Home, active: true },
  { key: 'workbench', label: '创作', to: '/workbench', icon: Feather, active: false },
  { key: 'docs', label: '指南', href: 'https://example.com/guide', icon: Compass, active: false },
]

describe('LiquidGlassNav', () => {
  beforeEach(() => {
    delete document.documentElement.dataset.motion
  })

  afterEach(() => {
    delete document.documentElement.dataset.motion
    globalThis.ResizeObserver = originalResizeObserver
    vi.restoreAllMocks()
  })

  it('渲染 RouterLink 与外部链接项，附朱砂线图标与中文标签，并在 jsdom（offsetWidth === 0）下立即显示激活回退胶囊', () => {
    const wrapper = mount(LiquidGlassNav, {
      props: { items: SAMPLE_ITEMS, ariaLabel: '主导航' },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    const nav = wrapper.get('[data-liquid-glass-nav]')
    expect(nav.attributes('aria-label')).toBe('主导航')
    expect(nav.classes()).toContain('liquid-glass-pill')

    const links = nav.findAll('a')
    expect(links).toHaveLength(3)
    expect(links[0]!.attributes('href')).toBe('/')
    expect(links[1]!.attributes('href')).toBe('/workbench')
    expect(links[2]!.attributes('href')).toBe('https://example.com/guide')

    const labels = links.map((link) => link.text().trim())
    expect(labels).toEqual(['首页', '创作', '指南'])

    for (const link of links) {
      const icon = link.get('svg')
      expect(icon.classes()).toContain('text-cinnabar')
      expect(icon.attributes('stroke-width')).toBe('1.85')
    }

    expect(links[0]!.attributes('aria-current')).toBe('page')
    expect(links[0]!.attributes('data-active')).toBe('true')
    expect(links[0]!.classes()).toContain('liquid-glass-active')
    expect(links[0]!.classes()).toContain('focus-visible:outline-solid')
    expect(links[0]!.classes()).not.toContain('focus-visible:outline-none')
    expect(links[1]!.attributes('aria-current')).toBeUndefined()
    expect(links[1]!.attributes('data-active')).toBeUndefined()
    expect(links[1]!.classes()).not.toContain('liquid-glass-active')

    const indicator = nav.get('[data-liquid-indicator]')
    expect(indicator.attributes('aria-hidden')).toBe('true')
    expect(indicator.classes()).toContain('liquid-glass-active')
    expect((indicator.element as HTMLElement).style.display).toBe('none')

    wrapper.unmount()
  })

  it('点击导航项时触发 select(item.key)', async () => {
    const wrapper = mount(LiquidGlassNav, {
      props: { items: SAMPLE_ITEMS },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.get('[data-liquid-glass-nav]').attributes('aria-label')).toBe('主导航')
    const links = wrapper.findAll('a')
    await links[1]!.trigger('click')
    await links[2]!.trigger('click')

    expect(wrapper.emitted('select')).toEqual([['workbench'], ['docs']])
    wrapper.unmount()
  })

  it('测量到非零宽度时定位滑动胶囊，切换激活项与 ResizeObserver 更新位置，减弱动效时禁用过渡并在卸载时 disconnect', async () => {
    const observerInstances = installMockResizeObserver()
    const wrapper = mount(LiquidGlassNav, {
      props: { items: SAMPLE_ITEMS },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })

    expect(wrapper.get('[data-liquid-glass-nav]').attributes('aria-label')).toBe('主导航')
    const links = wrapper.findAll('a').map((link) => link.element as HTMLElement)
    mockElementMetrics(links[0]!, 4, 80)
    mockElementMetrics(links[1]!, 86, 84)
    mockElementMetrics(links[2]!, 172, 82)

    expect(observerInstances).toHaveLength(1)
    observerInstances[0]!.trigger()
    await nextTick()

    const indicator = wrapper.get('[data-liquid-indicator]')
    expect((indicator.element as HTMLElement).style.display).not.toBe('none')
    expect((indicator.element as HTMLElement).style.transform).toBe('translateX(4px)')
    expect((indicator.element as HTMLElement).style.width).toBe('80px')
    expect(indicator.classes()).toContain('duration-300')
    expect(links[0]!.classList.contains('liquid-glass-active')).toBe(false)

    await wrapper.setProps({
      items: SAMPLE_ITEMS.map((item) => ({ ...item, active: item.key === 'workbench' })),
    })
    await nextTick()

    expect((indicator.element as HTMLElement).style.transform).toBe('translateX(86px)')
    expect((indicator.element as HTMLElement).style.width).toBe('84px')
    expect(links[1]!.getAttribute('aria-current')).toBe('page')
    expect(links[1]!.getAttribute('data-active')).toBe('true')
    expect(links[0]!.getAttribute('aria-current')).toBeNull()

    document.documentElement.dataset.motion = 'off'
    await wrapper.setProps({
      items: SAMPLE_ITEMS.map((item) => ({ ...item, active: item.key === 'docs' })),
    })
    await nextTick()

    expect((indicator.element as HTMLElement).style.transform).toBe('translateX(172px)')
    expect((indicator.element as HTMLElement).style.width).toBe('82px')
    expect(indicator.classes()).toContain('transition-none')
    expect(indicator.classes()).not.toContain('duration-300')

    wrapper.unmount()
    expect(observerInstances[0]!.disconnect).toHaveBeenCalledTimes(1)
  })
})

describe('BookCover · 线装书封回退态', () => {
  it('常规无图回退态展示左侧装订线与竖排书名', () => {
    const wrapper = mount(BookCover, {
      props: { title: '雾港夜行' },
    })

    const fallback = wrapper.get('[data-book-cover-fallback]')
    expect(fallback.find('[data-book-cover-stitch]').exists()).toBe(true)
    expect(fallback.get('.cinnabar-seal').classes()).toContain('shrink-0')
    const verticalTitle = fallback.get('.vertical-title')
    expect(verticalTitle.classes()).toContain('min-h-0')
    expect(verticalTitle.classes()).toContain('max-h-[58%]')
    expect(verticalTitle.classes()).toContain('max-w-full')
    expect(fallback.text()).toContain('雾港夜行')
    wrapper.unmount()
  })

  it('compact 模式隐藏装订线与竖排书名', () => {
    const wrapper = mount(BookCover, {
      props: { title: '雾港夜行', compact: true },
    })

    const fallback = wrapper.get('[data-book-cover-fallback]')
    expect(fallback.find('[data-book-cover-stitch]').exists()).toBe(false)
    expect(fallback.text()).not.toContain('雾港夜行')
    wrapper.unmount()
  })
})
