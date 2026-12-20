import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioCompare from '../StudioCompare.vue'

describe('StudioCompare · 版本对照', () => {
  it('渲染对照横幅、增删统计与段落级差异标记', () => {
    const wrapper = mount(StudioCompare, {
      props: {
        candidateText: '开场。\n中段有问题。\n收尾。',
        finalText: '开场。\n中段已修好。\n收尾。',
        candidateLabel: '候选 v3',
        finalLabel: '定稿 v3',
      },
    })

    expect(wrapper.find('[data-compare-banner]').text()).toContain('候选 v3')
    expect(wrapper.find('[data-compare-banner]').text()).toContain('定稿 v3')
    expect(wrapper.find('[data-compare-stats]').text()).toContain('新增')
    expect(wrapper.findAll('[data-diff-kind="same"]')).toHaveLength(2)
    expect(wrapper.findAll('[data-diff-kind="remove"]')).toHaveLength(1)
    expect(wrapper.findAll('[data-diff-kind="add"]')).toHaveLength(1)
    expect(wrapper.find('[data-diff-kind="add"]').classes()).toContain('diff-add')
    expect(wrapper.find('[data-diff-kind="remove"]').classes()).toContain('diff-del')
  })

  it('没有正文时展示占位', () => {
    const wrapper = mount(StudioCompare, { props: { candidateText: '', finalText: '' } })
    expect(wrapper.find('[data-studio-compare]').text()).toContain('暂无可对照的正文。')
  })
})
