import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioProcessPane from '../StudioProcessPane.vue'
import type { RunActivity } from '@/api/wholeBook'

const activity: RunActivity = {
  current: {
    runStatus: 'RUNNING',
    chapterOrdinal: 4,
    chapterKey: 'k4',
    stage: 'CRITIC',
    round: 2,
    node: 'CRITIC:2',
  },
  progress: { adopted: 3, ready: 1, running: 1, pending: 5, total: 10 },
  events: [
    { id: 'e1', at: '2026-12-20T08:00:00Z', kind: 'STAGE', chapterKey: 'k4', chapterOrdinal: 4, label: '写作完成' },
    { id: 'e2', at: '2026-12-20T08:02:00Z', kind: 'TOOL', chapterKey: 'k5', chapterOrdinal: 5, label: '别的章节' },
    { id: 'e3', at: '2026-12-20T08:03:00Z', kind: 'DECISION', label: '导演决策', detail: 'REVIEW_RANGE' },
  ],
}

describe('StudioProcessPane · 本章过程', () => {
  it('只展示本章与全局事件，并渲染当前阶段', () => {
    const wrapper = mount(StudioProcessPane, {
      props: { activity, chapterKey: 'k4', chapterOrdinal: 4 },
    })

    expect(wrapper.find('[data-process-current]').text()).toContain('CRITIC')
    expect(wrapper.find('[data-process-event="e1"]').exists()).toBe(true)
    expect(wrapper.find('[data-process-event="e2"]').exists()).toBe(false)
    expect(wrapper.find('[data-process-event="e3"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-process-event]')).toHaveLength(2)
  })

  it('空活动展示空态，刷新按钮派发 refresh', async () => {
    const wrapper = mount(StudioProcessPane, { props: { activity: null, chapterKey: 'k4' } })

    expect(wrapper.find('[data-process-empty]').text()).toBe('本章暂无过程记录')
    await wrapper.find('[data-process-refresh]').trigger('click')
    expect(wrapper.emitted('refresh')).toEqual([[]])
  })

  it('加载失败展示错误条而不是空态冒充', () => {
    const wrapper = mount(StudioProcessPane, {
      props: { activity: null, error: '活动流加载失败', chapterKey: 'k4' },
    })

    expect(wrapper.find('[role="alert"]').text()).toBe('活动流加载失败')
  })
})
