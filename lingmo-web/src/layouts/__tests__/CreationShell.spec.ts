import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import CreationShell from '../CreationShell.vue'

const STORAGE_KEY = 'lingmo:creator-panes'

function mountShell(props: Record<string, unknown> = {}) {
  return mount(CreationShell, {
    props: { bookTitle: '雾港夜话', chapterTitle: '第一章', ...props },
    slots: {
      left: '<div data-slot-left>目录</div>',
      default: '<div data-slot-main>稿纸</div>',
      right: '<div data-slot-right>流水线</div>',
    },
  })
}

describe('CreationShell · 可拖拽分栏与折叠/专注态', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  afterEach(() => {
    localStorage.clear()
  })

  it('默认渲染左右竖向分隔条并应用默认栏宽（208px / 372px）', () => {
    const wrapper = mountShell()

    const leftPane = wrapper.find('[data-creation-left-rail]')
    const rightPane = wrapper.find('[data-creation-right-rail]')
    const leftSplitter = wrapper.find('[data-splitter="left"]')
    const rightSplitter = wrapper.find('[data-splitter="right"]')

    expect(leftPane.exists()).toBe(true)
    expect(leftPane.attributes('style')).toContain('width: 208px')
    expect(rightPane.exists()).toBe(true)
    expect(rightPane.attributes('style')).toContain('width: 372px')

    expect(leftSplitter.exists()).toBe(true)
    expect(leftSplitter.attributes('role')).toBe('separator')
    expect(leftSplitter.attributes('aria-orientation')).toBe('vertical')
    expect(leftSplitter.attributes('aria-valuemin')).toBe('192')
    expect(leftSplitter.attributes('aria-valuemax')).toBe('300')
    expect(leftSplitter.attributes('aria-valuenow')).toBe('208')
    expect(leftSplitter.attributes('tabindex')).toBe('0')

    expect(rightSplitter.exists()).toBe(true)
    expect(rightSplitter.attributes('role')).toBe('separator')
    expect(rightSplitter.attributes('aria-orientation')).toBe('vertical')
    expect(rightSplitter.attributes('aria-valuemin')).toBe('320')
    expect(rightSplitter.attributes('aria-valuemax')).toBe('460')
    expect(rightSplitter.attributes('aria-valuenow')).toBe('372')
    expect(rightSplitter.attributes('tabindex')).toBe('0')
  })

  it('rightCollapsed=true 时隐藏右分隔条且右栏切为 w-11；focusMode=true 时隐藏双侧栏与双分隔条', () => {
    const collapsed = mountShell({ rightCollapsed: true })
    expect(collapsed.find('[data-splitter="left"]').exists()).toBe(true)
    expect(collapsed.find('[data-splitter="right"]').exists()).toBe(false)
    const rightPane = collapsed.find('[data-creation-right-rail]')
    expect(rightPane.classes()).toContain('w-11')
    expect(rightPane.attributes('style') ?? '').not.toContain('width:')

    const focused = mountShell({ focusMode: true })
    expect(focused.find('[data-creation-left-rail]').exists()).toBe(false)
    expect(focused.find('[data-creation-right-rail]').exists()).toBe(false)
    expect(focused.find('[data-splitter="left"]').exists()).toBe(false)
    expect(focused.find('[data-splitter="right"]').exists()).toBe(false)
  })

  it('键盘 ArrowLeft / ArrowRight 调节栏宽，双击恢复默认，并持久化到 lingmo:creator-panes', async () => {
    const wrapper = mountShell()
    const leftPane = wrapper.find('[data-creation-left-rail]')
    const rightPane = wrapper.find('[data-creation-right-rail]')
    const leftSplitter = wrapper.find('[data-splitter="left"]')
    const rightSplitter = wrapper.find('[data-splitter="right"]')

    await leftSplitter.trigger('keydown', { key: 'ArrowRight' })
    expect(leftPane.attributes('style')).toContain('width: 224px')
    expect(leftSplitter.attributes('aria-valuenow')).toBe('224')

    await leftSplitter.trigger('keydown', { key: 'ArrowLeft' })
    expect(leftPane.attributes('style')).toContain('width: 208px')
    expect(leftSplitter.attributes('aria-valuenow')).toBe('208')

    await rightSplitter.trigger('keydown', { key: 'ArrowLeft' })
    expect(rightPane.attributes('style')).toContain('width: 388px')
    expect(rightSplitter.attributes('aria-valuenow')).toBe('388')

    expect(JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}')).toEqual({ left: 208, right: 388 })

    await leftSplitter.trigger('keydown', { key: 'ArrowRight' })
    await leftSplitter.trigger('dblclick')
    expect(leftPane.attributes('style')).toContain('width: 208px')

    await rightSplitter.trigger('dblclick')
    expect(rightPane.attributes('style')).toContain('width: 372px')
    expect(JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}')).toEqual({ left: 208, right: 372 })
  })
})
