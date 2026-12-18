import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import InkReasoning from '../InkReasoning.vue'
import type { ReviewDigest } from '@/api/types'

const issue: NonNullable<ReviewDigest['issues']>[number] = {
  severity: 'MEDIUM',
  type: 'TIMELINE',
  evidence: '内文写「翻来覆去看了半宿」，但前一章说收到信距退潮只有约两小时。',
  problem: '回看时长的表述与已建立的时间线不吻合。',
  suggestion: '改为「反复看了几遍，直到把信纸的折痕都摸透了」。',
}

describe('InkReasoning · 单条审校问题三段式', () => {
  it('默认折叠，只显示严重级与问题摘要', () => {
    const wrapper = mount(InkReasoning, { props: { issue, index: 0 } })
    const toggle = wrapper.find('[data-issue-toggle]')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(wrapper.attributes('data-review-issue')).toBeDefined()
    expect(wrapper.text()).toContain('MEDIUM')
    expect(wrapper.text()).toContain('回看时长的表述与已建立的时间线不吻合')
    expect(wrapper.find('[data-issue-body]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('依据')
    wrapper.unmount()
  })

  it('展开后按「依据 → 问题 → 建议」展示，再点折叠', async () => {
    const wrapper = mount(InkReasoning, { props: { issue, index: 2 } })
    const toggle = wrapper.find('[data-issue-toggle]')
    const controls = toggle.attributes('aria-controls')
    expect(controls).toBeTruthy()

    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('true')
    const body = wrapper.find('[data-issue-body]')
    expect(body.exists()).toBe(true)
    expect(body.attributes('id')).toBe(controls)
    expect(wrapper.find('[data-issue-evidence]').text()).toContain('翻来覆去看了半宿')
    expect(wrapper.find('[data-issue-evidence] blockquote').exists()).toBe(true)
    expect(wrapper.find('[data-issue-problem]').text()).toContain('时间线不吻合')
    expect(wrapper.find('[data-issue-suggestion]').text()).toContain('摸透了')

    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(wrapper.find('[data-issue-body]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('旧数据缺字段时优雅降级：无三段内容也能展开看到问题', async () => {
    const wrapper = mount(InkReasoning, { props: { issue: { severity: 'LOW', problem: '措辞重复' }, index: 0 } })
    await wrapper.find('[data-issue-toggle]').trigger('click')
    expect(wrapper.find('[data-issue-body]').text()).toContain('措辞重复')
    expect(wrapper.find('[data-issue-evidence]').exists()).toBe(false)
    expect(wrapper.find('[data-issue-suggestion]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('完全没有 problem 时以 type 兜底', () => {
    const wrapper = mount(InkReasoning, { props: { issue: { severity: 'HIGH', type: 'CONTRADICTION' }, index: 0 } })
    expect(wrapper.text()).toContain('CONTRADICTION')
    wrapper.unmount()
  })
})
