import { defineComponent, h } from 'vue'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ChapterTree from '../ChapterTree.vue'
import type { ChapterDraft } from '@/api/types'

/** DropdownMenu/Item 桩：reka-ui 的 Portal 菜单在 jsdom 中不可达，这里只验证 ChapterTree 的发出契约 */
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

function mountTree(chapters: ChapterDraft[]) {
  return mount(ChapterTree, {
    props: { chapters, currentId: 1 },
    global: { stubs: { DropdownMenu: DropdownMenuStub, DropdownItem: DropdownItemStub } },
  })
}

const chapters: ChapterDraft[] = [
  { id: 1, number: 1, title: '第一章' },
  { id: 2, number: 2, title: '第二章' },
  { id: 3, number: 3, title: '第三章' },
]

describe('ChapterTree 章节删除与拖拽排序', () => {
  it('菜单中的删除项发出 delete 事件并携带目标章节', async () => {
    const wrapper = mountTree(chapters)

    const deleteButtons = wrapper.findAll('button').filter((b) => b.text().includes('删除章节'))
    expect(deleteButtons.length).toBe(3)
    await deleteButtons[1]!.trigger('click')

    expect(wrapper.emitted('delete')).toEqual([[{ id: 2, number: 2, title: '第二章' }]])
  })

  it('已发布章节的删除菜单项置灰不可点', () => {
    const wrapper = mountTree([{ ...chapters[0]!, publishedTime: '2026-12-01T00:00:00' }, ...chapters.slice(1)])

    const deleteButtons = wrapper.findAll('button').filter((b) => b.text().includes('删除章节'))
    expect(deleteButtons[0]!.attributes('disabled')).toBeDefined()
    expect(deleteButtons[1]!.attributes('disabled')).toBeUndefined()
  })

  it('拖拽首章到第三章上方发出 reorder 且携带新的 id 顺序', async () => {
    const wrapper = mountTree(chapters)
    const items = wrapper.findAll('li')

    await items[0]!.trigger('dragstart')
    await items[2]!.trigger('dragover')
    await items[2]!.trigger('drop')

    expect(wrapper.emitted('reorder')).toEqual([[[2, 3, 1]]])
  })

  it('拖到自身不发出 reorder', async () => {
    const wrapper = mountTree(chapters)
    const items = wrapper.findAll('li')

    await items[1]!.trigger('dragstart')
    await items[1]!.trigger('drop')

    expect(wrapper.emitted('reorder')).toBeUndefined()
  })

  it('「+」一次点击直接发出 create（建空白章），不打开 AI 弹窗', async () => {
    const wrapper = mountTree(chapters)

    await wrapper.find('button[aria-label="新增章节"]').trigger('click')

    expect(wrapper.emitted('create')).toEqual([[]])
    expect(wrapper.emitted('create-ai')).toBeUndefined()
  })

  it('头部显示「目录 · N 章」，条目带章号与紧凑字数', () => {
    const wrapper = mountTree([
      { id: 1, number: 1, title: '第一章', wordCount: 2100 },
      { id: 2, number: 2, title: '第二章', wordCount: 0 },
    ])

    expect(wrapper.find('[data-chapter-count]').text()).toBe('目录 · 2 章')
    expect(wrapper.findAll('[data-chapter-no]')[0]!.text()).toBe('1')
    expect(wrapper.findAll('[data-chapter-wc]')[0]!.text()).toBe('2.1k')
    expect(wrapper.findAll('[data-chapter-wc]')[1]!.text()).toBe('')
  })

  it('当前章用白底与朱砂左竖线标记，而非整块底色', () => {
    const wrapper = mountTree(chapters)
    const active = wrapper.findAll('button').find((b) => b.text().includes('第一章'))!

    expect(active.classes()).toContain('shadow-[inset_2px_0_0_var(--cinnabar)]')
    expect(active.classes()).toContain('bg-paper-surface')
  })

  it('空目录提示指向现有的新建按钮（笔形，不再写「+」）', () => {
    const wrapper = mountTree([])
    const hint = wrapper.find('nav p').text()

    expect(hint).toContain('笔')
    expect(hint).not.toContain('「+」')
  })

  it('下拉「AI 生成新章」保留并发出 create-ai', async () => {
    const wrapper = mountTree(chapters)
    const aiEntry = wrapper.findAll('button').find((b) => b.text().trim() === 'AI 生成新章')
    expect(aiEntry).toBeTruthy()

    await aiEntry!.trigger('click')

    expect(wrapper.emitted('create-ai')).toEqual([[]])
    expect(wrapper.emitted('create')).toBeUndefined()
  })
})
