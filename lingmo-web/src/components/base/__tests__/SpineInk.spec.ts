import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import SpineInk from '../SpineInk.vue'
import type { BookChapterVo } from '@/api/types'

function chapters(count: number): BookChapterVo[] {
  return Array.from({ length: count }, (_, i) => ({
    id: i + 1,
    chapterNum: i + 1,
    chapterName: `第${i + 1}章 风起`,
  }))
}

describe('SpineInk · 书脊墨线', () => {
  it('没有章节时不渲染书脊', () => {
    const wrapper = mount(SpineInk, {
      props: { chapters: [], currentIndex: -1, progress: 0, readIds: [] },
    })
    expect(wrapper.find('[data-spine-rail]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('按章节渲染刻度并标记当前章', () => {
    const wrapper = mount(SpineInk, {
      props: { chapters: chapters(10), currentIndex: 3, progress: 0, readIds: [] },
    })
    const ticks = wrapper.findAll('[data-spine-tick]')
    expect(ticks).toHaveLength(10)
    expect(ticks[3].attributes('data-current')).toBe('true')
    expect(ticks[0].attributes('data-current')).toBeUndefined()
    wrapper.unmount()
  })

  it('已读章节用淡痕标记，当前章不算已读刻度', () => {
    const wrapper = mount(SpineInk, {
      props: { chapters: chapters(10), currentIndex: 3, progress: 0, readIds: [1, 3] },
    })
    const ticks = wrapper.findAll('[data-spine-tick]')
    expect(ticks[0].attributes('data-read')).toBe('true')
    expect(ticks[2].attributes('data-read')).toBe('true')
    expect(ticks[3].attributes('data-read')).toBeUndefined()
    expect(ticks[4].attributes('data-read')).toBeUndefined()
    wrapper.unmount()
  })

  it('点击刻度发出章索引', async () => {
    const wrapper = mount(SpineInk, {
      props: { chapters: chapters(10), currentIndex: 0, progress: 0, readIds: [] },
    })
    await wrapper.findAll('[data-spine-tick]')[4].trigger('click')
    expect(wrapper.emitted('select')).toEqual([[4]])
    wrapper.unmount()
  })

  it('悬浮刻度显示章名', async () => {
    const wrapper = mount(SpineInk, {
      props: { chapters: chapters(10), currentIndex: 0, progress: 0, readIds: [] },
    })
    await wrapper.findAll('[data-spine-tick]')[2].trigger('mouseenter')
    expect(wrapper.find('[data-spine-label]').text()).toContain('第3章 风起')
    wrapper.unmount()
  })

  it('墨滴位置随章内滚动下移', () => {
    const wrapper = mount(SpineInk, {
      props: { chapters: chapters(10), currentIndex: 2, progress: 0.5, readIds: [] },
    })
    const drop = wrapper.find('[data-spine-drop]')
    expect(drop.attributes('style')).toContain('top: 25%')
    wrapper.unmount()
  })
})
