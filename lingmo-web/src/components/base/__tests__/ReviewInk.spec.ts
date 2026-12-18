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

  it('审校问题最多默认列出 4 条，每条可展开看依据/问题/建议', async () => {
    const issues = Array.from({ length: 5 }, (_, i) => ({
      severity: i === 0 ? 'HIGH' : 'MEDIUM',
      evidence: `证据 ${i}`,
      problem: `问题 ${i}`,
      suggestion: `建议 ${i}`,
    }))
    const wrapper = mount(ReviewInk, { props: { digest: { ...digest, issues } } })
    const rows = wrapper.findAll('[data-review-issue]')
    expect(rows).toHaveLength(4)
    expect(wrapper.text()).not.toContain('问题 4')

    const firstToggle = rows[0].find('[data-issue-toggle]')
    expect(firstToggle.attributes('aria-expanded')).toBe('false')
    await firstToggle.trigger('click')
    expect(firstToggle.attributes('aria-expanded')).toBe('true')
    expect(rows[0].find('[data-issue-evidence]').text()).toContain('证据 0')
    expect(rows[0].find('[data-issue-suggestion]').text()).toContain('建议 0')
    expect(rows[0].text()).toContain('依据')
    expect(rows[0].text()).toContain('建议')
    wrapper.unmount()
  })
})
