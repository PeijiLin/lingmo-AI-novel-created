import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ReviewInk from '../ReviewInk.vue'
import type { ReviewDigest } from '@/api/types'

const digest: ReviewDigest = {
  approved: false,
  overallScore: 6,
  readOnScore: 4,
  summary: '章末钩子偏弱',
  scores: {
    PLOT_ADVANCE: 4,
    CHARACTER: 3,
    CONFLICT: 2,
    PACING: 5,
    PROSE: 4,
    ENDING_HOOK: 1,
  },
  lowDimensions: ['CONFLICT', 'ENDING_HOOK'],
}

describe('ReviewInk · 六维墨评', () => {
  it('六条墨评横条按分数填充，低分维点朱砂', () => {
    const wrapper = mount(ReviewInk, { props: { digest } })
    const bars = wrapper.findAll('[data-dimension]')
    expect(bars).toHaveLength(6)
    expect(bars[0].attributes('data-score')).toBe('4')
    expect(bars[0].find('[data-low]').exists()).toBe(false)
    expect(bars[2].attributes('data-low')).toBe('true')
    expect(bars[5].attributes('data-low')).toBe('true')
    expect(wrapper.text()).toContain('章末钩子')
    expect(wrapper.text()).toContain('章末钩子偏弱')
    wrapper.unmount()
  })

  it('总评按 1-10、六维按 0-5 标注，完成态没有等待文案', () => {
    const wrapper = mount(ReviewInk, { props: { digest } })
    expect(wrapper.text()).toContain('总评 6 / 10')
    expect(wrapper.text()).toContain('六维 0 — 5')
    expect(wrapper.text()).not.toContain('等待审校')
    wrapper.unmount()
  })

  it('只有总评没有六维时说明降级，而不是显示等待审校', () => {
    const wrapper = mount(ReviewInk, { props: { digest: { overallScore: 7 } } })
    expect(wrapper.findAll('[data-dimension]')).toHaveLength(0)
    expect(wrapper.text()).toContain('总评 7 / 10')
    expect(wrapper.text()).toContain('仅返回总评')
    expect(wrapper.text()).not.toContain('等待审校')
    wrapper.unmount()
  })

  it('无分数时展示等待审校，不渲染横条', () => {
    const wrapper = mount(ReviewInk)
    expect(wrapper.findAll('[data-dimension]')).toHaveLength(0)
    expect(wrapper.text()).toContain('等待审校')
    wrapper.unmount()
  })
})
