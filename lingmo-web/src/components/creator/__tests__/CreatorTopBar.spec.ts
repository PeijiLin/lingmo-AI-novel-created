import { defineComponent, h } from 'vue'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import CreatorTopBar from '../CreatorTopBar.vue'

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

function mountBar(studioEntry: boolean) {
  return mount(CreatorTopBar, {
    props: { studioEntry },
    global: {
      stubs: {
        DropdownMenu: DropdownMenuStub,
        DropdownItem: DropdownItemStub,
      },
    },
  })
}

describe('CreatorTopBar · 章节创作台入口', () => {
  it('有整书任务时显示「章节创作台」菜单项并发出 open-studio', async () => {
    const wrapper = mountBar(true)
    const item = wrapper.findAll('button').find((b) => b.text().includes('章节创作台'))
    expect(item).toBeTruthy()
    await item!.trigger('click')
    expect(wrapper.emitted('open-studio')).toHaveLength(1)
  })

  it('无整书任务时不显示「章节创作台」菜单项', () => {
    const wrapper = mountBar(false)
    const item = wrapper.findAll('button').find((b) => b.text().includes('章节创作台'))
    expect(item).toBeUndefined()
  })
})
