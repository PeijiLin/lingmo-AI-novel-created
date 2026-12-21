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

  it('超长章标题不撑破布局（输入保持 min-w-0 与 flex-1）', () => {
    const wrapper = mountBar({ chapterTitle: '这是一个非常非常长的章节标题'.repeat(4) })
    const input = wrapper.find('input[aria-label="章节标题"]')

    expect(input.classes()).toContain('min-w-0')
    expect(input.classes()).toContain('flex-1')
  })
})
