import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import EventTimeline from '../EventTimeline.vue'
import type { WorldEventVo } from '@/api/types'

const events: WorldEventVo[] = [
  { id: 1, chapterNum: 1, dayIndex: 3, timeKind: 'RELATIVE_RESOLVED', narrativeMode: 'NORMAL', eventDesc: '甲论剑', location: '青云山', participants: [201], participantNames: ['林澈'], causedBy: null },
  { id: 2, chapterNum: 2, dayIndex: null, timeKind: 'UNKNOWN', narrativeMode: 'DREAM', eventDesc: '乙梦中', participants: [202], causedBy: 1 },
]

describe('EventTimeline', () => {
  it('渲染事件卡、故事天与地点；点击跳章 emit jump', async () => {
    const wrapper = mount(EventTimeline, { props: { events } })
    expect(wrapper.text()).toContain('甲论剑')
    expect(wrapper.text()).toContain('第 3 天')
    expect(wrapper.text()).toContain('青云山')
    expect(wrapper.text()).toContain('乙梦中')
    // 有时间接给名字就显示名字，没有则回退角色 ID
    expect(wrapper.find('[data-event-id="1"]').text()).toContain('参与者：林澈')
    expect(wrapper.find('[data-event-id="2"]').text()).toContain('参与者：202')
    const card = wrapper.find('[data-event-id="1"]')
    await card.trigger('click')
    expect(wrapper.emitted('jump')).toEqual([[1]])
    wrapper.unmount()
  })

  it('空事件显示墨晕空状态', () => {
    const wrapper = mount(EventTimeline, { props: { events: [] } })
    expect(wrapper.text()).toContain('还没有事件')
    wrapper.unmount()
  })
})
