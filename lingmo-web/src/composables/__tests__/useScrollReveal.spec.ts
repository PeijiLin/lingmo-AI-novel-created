import { defineComponent, h, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { isMotionReduced, useScrollReveal } from '../useScrollReveal'

interface MockObserverInstance {
  callback: IntersectionObserverCallback
  options?: IntersectionObserverInit
  observe: ReturnType<typeof vi.fn>
  unobserve: ReturnType<typeof vi.fn>
  disconnect: ReturnType<typeof vi.fn>
}

function createMockIntersectionObserver() {
  const instances: MockObserverInstance[] = []

  class MockIntersectionObserver implements IntersectionObserver {
    readonly root: Element | Document | null
    readonly rootMargin: string
    readonly thresholds: ReadonlyArray<number>
    readonly observe = vi.fn()
    readonly unobserve = vi.fn()
    readonly disconnect = vi.fn()
    readonly takeRecords = vi.fn(() => [])

    constructor(callback: IntersectionObserverCallback, options?: IntersectionObserverInit) {
      this.root = options?.root ?? null
      this.rootMargin = options?.rootMargin ?? '0px'
      this.thresholds = Array.isArray(options?.threshold)
        ? options.threshold
        : [options?.threshold ?? 0]
      instances.push({
        callback,
        options,
        observe: this.observe,
        unobserve: this.unobserve,
        disconnect: this.disconnect,
      })
    }
  }

  return { MockIntersectionObserver, instances }
}

function createHarness(count = 2) {
  let revealAll: (() => void) | undefined
  const Comp = defineComponent({
    setup() {
      const rootRef = ref<HTMLElement | null>(null)
      const api = useScrollReveal(rootRef)
      revealAll = api.revealAll
      return () =>
        h(
          'div',
          { ref: rootRef, class: 'reveal-root' },
          Array.from({ length: count }, (_, idx) =>
            h('section', { 'data-reveal': '', 'data-index': String(idx) }),
          ),
        )
    },
  })
  const wrapper = mount(Comp)
  const root = wrapper.element as HTMLElement
  const items = Array.from(root.querySelectorAll<HTMLElement>('[data-reveal]'))
  return { wrapper, root, items, revealAll: () => revealAll?.() }
}

function stubMatchMedia(matches: boolean) {
  vi.stubGlobal(
    'matchMedia',
    vi.fn((query: string) => ({
      matches: query === '(prefers-reduced-motion: reduce)' ? matches : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  )
}

describe('useScrollReveal', () => {
  beforeEach(() => {
    delete document.documentElement.dataset.motion
    stubMatchMedia(false)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
    delete document.documentElement.dataset.motion
  })

  it('缺少 IntersectionObserver 时不设置 data-reveal-ready，并立即显示所有元素', () => {
    vi.stubGlobal('IntersectionObserver', undefined)
    const { wrapper, root, items } = createHarness(2)

    expect(root.dataset.revealReady).toBeUndefined()
    expect(items.every((el) => el.dataset.revealed === 'true')).toBe(true)

    wrapper.unmount()
  })

  it('prefers-reduced-motion: reduce 匹配时 isMotionReduced 为 true，并立即显示所有元素', () => {
    stubMatchMedia(true)
    const { MockIntersectionObserver, instances } = createMockIntersectionObserver()
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    expect(isMotionReduced()).toBe(true)
    const { wrapper, root, items } = createHarness(2)

    expect(root.dataset.revealReady).toBeUndefined()
    expect(items.every((el) => el.dataset.revealed === 'true')).toBe(true)
    expect(instances).toHaveLength(0)

    wrapper.unmount()
  })

  it('html[data-motion="off"] 时 isMotionReduced 为 true，并立即显示所有元素', () => {
    document.documentElement.dataset.motion = 'off'
    const { MockIntersectionObserver, instances } = createMockIntersectionObserver()
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    expect(isMotionReduced()).toBe(true)
    const { wrapper, root, items } = createHarness(2)

    expect(root.dataset.revealReady).toBeUndefined()
    expect(items.every((el) => el.dataset.revealed === 'true')).toBe(true)
    expect(instances).toHaveLength(0)

    wrapper.unmount()
  })

  it('开启动效且支持 IntersectionObserver 时：观察元素、交叉后显示并取消观察、1500ms 兜底显示、卸载时断开', () => {
    vi.useFakeTimers()
    const { MockIntersectionObserver, instances } = createMockIntersectionObserver()
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    expect(isMotionReduced()).toBe(false)
    const { wrapper, root, items } = createHarness(2)
    const [first, second] = items

    expect(root.dataset.revealReady).toBe('true')
    expect(instances).toHaveLength(1)
    const observer = instances[0]!
    expect(observer.options).toEqual({
      threshold: 0.12,
      rootMargin: '0px 0px -32px 0px',
    })
    // jsdom getBoundingClientRect() 返回全 0，不应误判为已在视口内
    expect(first!.dataset.revealed).toBeUndefined()
    expect(second!.dataset.revealed).toBeUndefined()
    expect(observer.observe).toHaveBeenCalledTimes(2)
    expect(observer.observe).toHaveBeenCalledWith(first)
    expect(observer.observe).toHaveBeenCalledWith(second)

    observer.callback(
      [
        {
          isIntersecting: false,
          target: second!,
        } as unknown as IntersectionObserverEntry,
        {
          isIntersecting: true,
          target: first!,
        } as unknown as IntersectionObserverEntry,
      ],
      {} as IntersectionObserver,
    )

    expect(first!.dataset.revealed).toBe('true')
    expect(observer.unobserve).toHaveBeenCalledTimes(1)
    expect(observer.unobserve).toHaveBeenCalledWith(first)
    expect(second!.dataset.revealed).toBeUndefined()

    vi.advanceTimersByTime(1499)
    expect(second!.dataset.revealed).toBeUndefined()

    vi.advanceTimersByTime(1)
    expect(second!.dataset.revealed).toBe('true')

    wrapper.unmount()
    expect(observer.disconnect).toHaveBeenCalledTimes(1)
  })

  it('首屏非零高度且 top < innerHeight 的元素立即显示，仅观察首屏外元素', () => {
    vi.useFakeTimers()
    const { MockIntersectionObserver, instances } = createMockIntersectionObserver()
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)
    const rectSpy = vi
      .spyOn(HTMLElement.prototype, 'getBoundingClientRect')
      .mockImplementation(function (this: HTMLElement) {
        const isFirst = this.dataset.index === '0'
        return {
          top: isFirst ? 120 : window.innerHeight + 200,
          bottom: isFirst ? 220 : window.innerHeight + 300,
          left: 0,
          right: 100,
          width: 100,
          height: 100,
          x: 0,
          y: isFirst ? 120 : window.innerHeight + 200,
          toJSON: () => ({}),
        }
      })

    const { wrapper, items } = createHarness(2)
    const [first, second] = items
    const observer = instances[0]!

    expect(first!.dataset.revealed).toBe('true')
    expect(second!.dataset.revealed).toBeUndefined()
    expect(observer.observe).toHaveBeenCalledTimes(1)
    expect(observer.observe).toHaveBeenCalledWith(second)

    wrapper.unmount()
    rectSpy.mockRestore()
  })

  it('revealAll 可手动立即显示所有元素并清理兜底定时器', () => {
    vi.useFakeTimers()
    const { MockIntersectionObserver, instances } = createMockIntersectionObserver()
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    const { wrapper, items, revealAll } = createHarness(2)
    const observer = instances[0]!

    revealAll()

    expect(items.every((el) => el.dataset.revealed === 'true')).toBe(true)
    expect(observer.unobserve).toHaveBeenCalledTimes(2)
    expect(vi.getTimerCount()).toBe(0)

    wrapper.unmount()
    expect(observer.disconnect).toHaveBeenCalledTimes(1)
  })

  it('兜底定时器尚未到期时卸载组件会立即清理定时器', () => {
    vi.useFakeTimers()
    const { MockIntersectionObserver, instances } = createMockIntersectionObserver()
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    const { wrapper } = createHarness(2)
    const observer = instances[0]!
    expect(vi.getTimerCount()).toBe(1)

    wrapper.unmount()
    expect(observer.disconnect).toHaveBeenCalledTimes(1)
    expect(vi.getTimerCount()).toBe(0)
  })
})
