import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { defineComponent, h } from 'vue'
import CreatorTopBar from '../CreatorTopBar.vue'

const DropdownMenuStub = defineComponent({
  name: 'DropdownMenu',
  setup(_, { slots }) {
    return () => h('div', [slots.trigger?.(), slots.default?.()])
  },
})
const DropdownItemStub = defineComponent({
  name: 'DropdownItem',
  emits: ['select'],
  setup(_, { slots, emit }) {
    return () => h('button', { type: 'button', onClick: (e: Event) => emit('select', e) }, slots.default?.())
  },
})

function mountBar(props: Record<string, unknown> = {}) {
  return mount(CreatorTopBar, {
    props: { bookTitle: '雾港夜话', chapterTitle: '第三章 雪落山门', canonPageCount: 3, pendingReviewCount: 2, ...props },
    global: { stubs: { DropdownMenu: DropdownMenuStub, DropdownItem: DropdownItemStub } },
  })
}

describe('CreatorTopBar · 样张平铺', () => {
  it('返回键带书名，正典显示页数，人审显示计数', () => {
    const wrapper = mountBar()

    expect(wrapper.find('[data-topbar-back]').text()).toContain('雾港夜话')
    expect(wrapper.find('[data-topbar-canon]').text()).toContain('正典 3 页')
    expect(wrapper.find('[data-topbar-review]').text()).toContain('2')
  })

  it('正典/人审/整书按钮分别发出对应事件', async () => {
    const wrapper = mountBar()

    await wrapper.find('[data-topbar-canon]').trigger('click')
    await wrapper.find('[data-topbar-review]').trigger('click')
    await wrapper.find('[data-topbar-creation]').trigger('click')

    expect(wrapper.emitted('open-canon')).toHaveLength(1)
    expect(wrapper.emitted('open-review')).toHaveLength(1)
    expect(wrapper.emitted('open-creation')).toHaveLength(1)
  })

  it('窄屏「更多」保留全部入口，平铺组在 lg 以下隐藏', () => {
    const wrapper = mountBar()

    expect(wrapper.find('[data-topbar-more]').exists()).toBe(true)
    const flat = wrapper.find('[data-topbar-flat]')
    expect(flat.classes()).toContain('hidden')
    expect(flat.classes()).toContain('lg:flex')
    const labels = wrapper.findAll('button').map((b) => b.text())
    expect(labels.some((t) => t.includes('章节目录'))).toBe(true)
    expect(labels.some((t) => t.includes('人审队列'))).toBe(true)
  })

  it('菜单入口真实接线：点「章节目录」发出 open-chapters', async () => {
    const wrapper = mountBar()
    const entry = wrapper.findAll('button').find((b) => b.text().trim() === '章节目录')!

    await entry.trigger('click')

    expect(wrapper.emitted('open-chapters')).toHaveLength(1)
  })

  it('可访问名称包含可见文案（WCAG 2.5.3 label in name）', () => {
    const wrapper = mountBar()

    expect(wrapper.find('[data-topbar-back]').attributes('aria-label')).toContain('雾港夜话')
    const canon = wrapper.find('[data-topbar-canon]')
    expect(canon.attributes('aria-label')).toContain('正典 3 页')
  })

  it('超长章标题不撑破布局（输入保持 min-w-0 与 flex-1）', () => {
    const wrapper = mountBar({ chapterTitle: '这是一个非常非常长的章节标题'.repeat(4) })
    const input = wrapper.find('input[aria-label="章节标题"]')

    expect(input.classes()).toContain('min-w-0')
    expect(input.classes()).toContain('flex-1')
  })

  it('「更多」在所有宽度都可用，保留编辑作品信息入口；保存草稿已提升至顶栏常驻按钮', () => {
    const wrapper = mountBar()

    // 宽屏平铺只覆盖常用入口；「更多」不能整体隐藏，否则编辑作品信息在桌面端无入口
    expect(wrapper.find('[data-topbar-more]').classes()).not.toContain('lg:hidden')
    const more = wrapper.find('[data-topbar-more]').element.parentElement!
    expect(more.textContent).not.toContain('保存草稿')
    const labels = wrapper.findAll('button').map((b) => b.text())
    expect(labels.some((t) => t.includes('编辑作品信息'))).toBe(true)
  })

  it('顶栏显式保存按钮常驻，区分未保存 / 失败 / 已保存状态且不占用朱砂主色', async () => {
    const clean = mountBar({ dirty: false, saveHint: '已保存 10:20' })
    const cleanBtn = clean.find('[data-creator-save]')
    expect(cleanBtn.exists()).toBe(true)
    expect(cleanBtn.text()).toContain('已保存')
    expect(cleanBtn.classes().join(' ')).not.toContain('bg-cinnabar')
    await cleanBtn.trigger('click')
    expect(clean.emitted('save')).toHaveLength(1)

    const dirty = mountBar({ dirty: true })
    const dirtyBtn = dirty.find('[data-creator-save]')
    expect(dirtyBtn.text()).toContain('保存草稿')
    expect(dirtyBtn.text()).toContain('*')
    expect(dirtyBtn.attributes('title')).toContain('Ctrl+S')
    expect(dirtyBtn.classes().join(' ')).not.toContain('bg-cinnabar')
    await dirtyBtn.trigger('click')
    expect(dirty.emitted('save')).toHaveLength(1)

    const errored = mountBar({ dirty: true, saveState: 'error' })
    const errBtn = errored.find('[data-creator-save]')
    expect(errBtn.text()).toContain('重试保存')
    expect(errBtn.classes().join(' ')).not.toContain('bg-cinnabar')
    await errBtn.trigger('click')
    expect(errored.emitted('save')).toHaveLength(1)

    const cinnabarButtons = dirty.findAll('button').filter((b) => b.classes().includes('bg-cinnabar'))
    expect(cinnabarButtons).toHaveLength(1)
    expect(cinnabarButtons[0].attributes('aria-label')).toBe('发布')
  })

  it('专注模式在任何宽度都可见（不进 lg 平铺组）', () => {
    const wrapper = mountBar()
    const focus = wrapper.find('[data-topbar-focus]')

    expect(focus.exists()).toBe(true)
    expect(focus.classes()).not.toContain('hidden')
    expect(wrapper.find('[data-topbar-flat]').find('[data-topbar-focus]').exists()).toBe(false)
  })
})
