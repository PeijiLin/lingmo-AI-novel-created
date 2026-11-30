import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import DraftCompare from '../DraftCompare.vue'

const drafts = [
  { variant: 1, text: '甲稿正文', tokens: 800 },
  { variant: 2, text: '乙稿正文', tokens: 1200, rejected: false },
]

describe('DraftCompare · 双稿对比', () => {
  it('并排甲乙稿，按 token 密度画墨条并标出胜稿', () => {
    const wrapper = mount(DraftCompare, { props: { drafts, winner: 'B' } })
    const cards = wrapper.findAll('[data-draft-card]')
    expect(cards).toHaveLength(2)
    expect(cards[0].text()).toContain('甲稿')
    expect(cards[1].attributes('data-winner')).toBe('true')
    expect(cards[0].find('[data-ink-density]').attributes('style')).toContain('width')
    wrapper.unmount()
  })

  it('点「用此稿」盖章并发出采纳事件', async () => {
    const wrapper = mount(DraftCompare, { props: { drafts, winner: null } })
    await wrapper.findAll('[data-adopt-draft]')[1].trigger('click')
    expect(wrapper.emitted('adopt')).toEqual([['乙稿正文']])
    expect(wrapper.findAll('[data-draft-card]')[1].attributes('data-chosen')).toBe('true')
    wrapper.unmount()
  })

  it('没有双稿时展示等待文案', () => {
    const wrapper = mount(DraftCompare)
    expect(wrapper.text()).toContain('等待双稿')
    wrapper.unmount()
  })
})
