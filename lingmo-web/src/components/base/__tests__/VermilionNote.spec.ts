import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'
import VermilionNote from '../VermilionNote.vue'
import type { VermilionNote as Note } from '@/composables/useAiCreation'

function noteWith(text: string, status: Note['status'] = 'streaming'): Note {
  return { id: 1, kind: '续写', label: '本章末尾', text, anchorPos: 0, status }
}

/** jsdom 无布局：手动桩掉正文区的滚动几何。 */
function stubGeometry(el: HTMLElement, scrollHeight: number) {
  const state = { scrollHeight, clientHeight: 200, scrollTop: 0 }
  Object.defineProperty(el, 'scrollHeight', { configurable: true, get: () => state.scrollHeight })
  Object.defineProperty(el, 'clientHeight', { configurable: true, get: () => state.clientHeight })
  Object.defineProperty(el, 'scrollTop', {
    configurable: true,
    get: () => state.scrollTop,
    set: (v: number) => {
      state.scrollTop = v
    },
  })
  return state
}

describe('VermilionNote 流式自动滚动', () => {
  it('流式正文增长时自动贴到底部', async () => {
    const wrapper = mount(VermilionNote, { props: { note: noteWith('开头') } })
    const body = wrapper.find('.vermilion-note .max-h-56').element as HTMLElement
    const geo = stubGeometry(body, 400)
    await nextTick()

    await wrapper.setProps({ note: noteWith('开头'.repeat(100)) })
    await nextTick()
    await nextTick()

    expect(geo.scrollTop).toBe(400)
    wrapper.unmount()
  })

  it('用户手动上滚后暂停贴底，回到近底部后恢复', async () => {
    const wrapper = mount(VermilionNote, { props: { note: noteWith('开头') } })
    const body = wrapper.find('.vermilion-note .max-h-56').element as HTMLElement
    const geo = stubGeometry(body, 400)
    await nextTick()

    // 用户往上滚：距底部 300px
    geo.scrollTop = 100
    body.dispatchEvent(new Event('scroll'))
    await wrapper.setProps({ note: noteWith('甲'.repeat(200)) })
    await nextTick()
    await nextTick()
    expect(geo.scrollTop).toBe(100)

    // 用户滚回近底部（800 - 200 = 600）
    geo.scrollHeight = 800
    geo.scrollTop = 600
    body.dispatchEvent(new Event('scroll'))
    await wrapper.setProps({ note: noteWith('乙'.repeat(300)) })
    await nextTick()
    await nextTick()
    expect(geo.scrollTop).toBe(800)
    wrapper.unmount()
  })

  it('REVISION 清空正文后重新贴底', async () => {
    const wrapper = mount(VermilionNote, { props: { note: noteWith('旧稿') } })
    const body = wrapper.find('.vermilion-note .max-h-56').element as HTMLElement
    const geo = stubGeometry(body, 400)
    await nextTick()

    geo.scrollTop = 0
    body.dispatchEvent(new Event('scroll'))
    await wrapper.setProps({ note: noteWith('') })
    await nextTick()
    await wrapper.setProps({ note: noteWith('新稿'.repeat(100)) })
    await nextTick()
    await nextTick()

    expect(geo.scrollTop).toBe(400)
    wrapper.unmount()
  })
})

describe('VermilionNote 对照与定位（QA #02）', () => {
  const diff = {
    currentLabel: '原选区',
    currentText: '夜色渐沉。',
    newLabel: '润色稿',
    newText: '暮色四合，夜色渐沉。',
  }

  it('提供对照信息时显示「对照」按钮，点开后并排展示两栏', async () => {
    const wrapper = mount(VermilionNote, {
      props: { note: noteWith('暮色四合。', 'ready'), diff },
    })
    const toggle = wrapper.find('[aria-label="查看对照"]')
    expect(toggle.exists()).toBe(true)
    expect(wrapper.find('[data-note-diff]').exists()).toBe(false)

    await toggle.trigger('click')
    const diffBox = wrapper.find('[data-note-diff]')
    expect(diffBox.exists()).toBe(true)
    expect(diffBox.text()).toContain('原选区')
    expect(diffBox.text()).toContain('润色稿')
    expect(diffBox.text()).toContain('夜色渐沉')
    wrapper.unmount()
  })

  it('仅提供 diffFor 时点击「对照」惰性求值并渲染 NoteDiffPreview', async () => {
    let calls = 0
    const wrapper = mount(VermilionNote, {
      props: {
        note: noteWith('暮色四合。', 'ready'),
        diffFor: () => {
          calls += 1
          return diff
        },
      },
    })
    expect(calls).toBe(0)
    expect(wrapper.find('[data-note-diff]').exists()).toBe(false)

    await wrapper.get('[aria-label="查看对照"]').trigger('click')
    expect(calls).toBe(1)
    const diffBox = wrapper.find('[data-note-diff]')
    expect(diffBox.exists()).toBe(true)
    expect(diffBox.text()).toContain('原选区')
    expect(diffBox.text()).toContain('润色稿')
    expect(diffBox.text()).toContain('夜色渐沉')
    wrapper.unmount()
  })

  it('不提供对照信息时没有对照按钮', () => {
    const wrapper = mount(VermilionNote, { props: { note: noteWith('稿', 'ready') } })
    expect(wrapper.find('[aria-label="查看对照"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('showLocate 时「定位」发出 locate 事件', async () => {
    const wrapper = mount(VermilionNote, {
      props: { note: noteWith('稿', 'ready'), showLocate: true },
    })
    await wrapper.find('[aria-label="定位到稿纸锚点"]').trigger('click')
    expect(wrapper.emitted('locate')).toEqual([[1]])
    wrapper.unmount()
  })

  it('采纳方式按朱批类型说明（续写=追加，审校=全章替换）', () => {
    const continuation = mount(VermilionNote, { props: { note: noteWith('稿', 'ready') } })
    expect(continuation.text()).toContain('采纳后追加到本章末尾')
    continuation.unmount()

    const review = mount(VermilionNote, {
      props: { note: { id: 2, kind: '审校', label: '全章审校', text: '稿', anchorPos: 0, status: 'ready' } },
    })
    expect(review.text()).toContain('全章替换')
    review.unmount()
  })
})
