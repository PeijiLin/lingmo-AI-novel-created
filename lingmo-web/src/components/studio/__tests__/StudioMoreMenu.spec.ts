import { defineComponent, h } from 'vue'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioMoreMenu from '../StudioMoreMenu.vue'

/** DropdownMenu/Item 桩：reka-ui 的 Portal 菜单在 jsdom 中不可达，这里只验证菜单发出的事件契约 */
const DropdownMenuStub = defineComponent({
  name: 'DropdownMenu',
  setup(_, { slots }) {
    return () => h('div', [slots.trigger?.(), slots.default?.()])
  },
})

const DropdownItemStub = defineComponent({
  name: 'DropdownItem',
  props: { disabled: { type: Boolean, default: false } },
  emits: ['select'],
  setup(props, { slots, emit }) {
    return () =>
      h(
        'button',
        {
          type: 'button',
          disabled: props.disabled,
          onClick: (event: Event) => emit('select', event),
        },
        slots.default?.(),
      )
  },
})

function mountMenu() {
  return mount(StudioMoreMenu, {
    global: {
      stubs: {
        DropdownMenu: DropdownMenuStub,
        DropdownItem: DropdownItemStub,
      },
    },
  })
}

describe('StudioMoreMenu · 章节创作台保留旧能力入口', () => {
  it('提供 AI 流水线、作品信息、正典、人审与整书创作入口', () => {
    const wrapper = mountMenu()
    const labels = wrapper.findAll('button').map((b) => b.text())
    expect(labels.join('|')).toContain('AI 流水线')
    expect(labels.join('|')).toContain('编辑作品信息')
    expect(labels.join('|')).toContain('正典设定')
    expect(labels.join('|')).toContain('人审队列')
    expect(labels.join('|')).toContain('整书创作')
  })

  it('点击各菜单项发出对应事件', async () => {
    const wrapper = mountMenu()
    const items = wrapper.findAll('button')
    const click = async (label: string) => {
      const target = items.find((b) => b.text().includes(label))
      expect(target).toBeTruthy()
      await target!.trigger('click')
    }
    await click('AI 流水线')
    await click('编辑作品信息')
    await click('正典设定')
    await click('人审队列')
    await click('整书创作')

    expect(wrapper.emitted('open-pipeline')).toHaveLength(1)
    expect(wrapper.emitted('edit-book')).toHaveLength(1)
    expect(wrapper.emitted('open-canon')).toHaveLength(1)
    expect(wrapper.emitted('open-review')).toHaveLength(1)
    expect(wrapper.emitted('open-creation')).toHaveLength(1)
  })
})
