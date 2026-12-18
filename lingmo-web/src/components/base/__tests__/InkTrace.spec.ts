import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import InkTrace from '../InkTrace.vue'
import type { TraceEntry } from '@/utils/trace'

const entries: TraceEntry[] = [
  { key: 'STEP:n:1', kind: 'STEP', status: 'done', nodeId: 'WRITER:1', step: 1, detail: '本步完成' },
  { key: 'TOOL:n:2:c1', kind: 'TOOL', status: 'failed', tool: 'wiki.get', step: 2, detail: '工具执行失败：超时' },
]

describe('InkTrace · 步骤轨迹', () => {
  it('按 kind 渲染并默认折叠详情', () => {
    const wrapper = mount(InkTrace, { props: { entries } })
    expect(wrapper.findAll('[data-trace-entry]')).toHaveLength(2)
    expect(wrapper.text()).toContain('工具')
    expect(wrapper.text()).toContain('失败')
    expect(wrapper.text()).not.toContain('工具执行失败：超时')
    wrapper.unmount()
  })

  it('失败项作为实时播报，详情可键盘展开', async () => {
    const wrapper = mount(InkTrace, { props: { entries } })
    const failed = wrapper.find('[data-trace-entry="TOOL:n:2:c1"]')
    expect(failed.find('[role="alert"]').exists()).toBe(true)
    const toggle = failed.find('button')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    await toggle.trigger('click')
    expect(toggle.attributes('aria-expanded')).toBe('true')
    expect(failed.text()).toContain('工具执行失败：超时')
    wrapper.unmount()
  })

  it('超过上限折叠并提示剩余步数', () => {
    const many: TraceEntry[] = Array.from({ length: 5 }, (_, i) => ({
      key: `k${i}`,
      kind: 'STEP',
      status: 'done',
    }))
    const wrapper = mount(InkTrace, { props: { entries: many, max: 3 } })
    expect(wrapper.findAll('[data-trace-entry]')).toHaveLength(3)
    expect(wrapper.text()).toContain('另有 2 步')
    wrapper.unmount()
  })
})
