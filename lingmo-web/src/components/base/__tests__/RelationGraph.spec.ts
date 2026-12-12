import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import RelationGraph from '../RelationGraph.vue'
import type { RelationEdgeView, RelationNodeView } from '@/utils/relationGraph'

const nodes: RelationNodeView[] = [
  { id: 10, name: '李三', x: 0, y: 0, degree: 2, synced: true },
  { id: 11, name: '王五', x: 100, y: 0, degree: 1, synced: false },
  { id: 12, name: '赵六', x: -100, y: 0, degree: 1, synced: true },
]

function edge(patch: Partial<RelationEdgeView> = {}): RelationEdgeView {
  return { id: 1, from: 10, to: 11, state: 'active', type: '师徒', intensity: 5, ...patch }
}

function mountGraph(props: Partial<InstanceType<typeof RelationGraph>['$props']> = {}) {
  return mount(RelationGraph, { props: { nodes: [], edges: [], ...props } })
}

describe('RelationGraph · 渲染', () => {
  it('没有角色时展示清单空状态文案', () => {
    const wrapper = mountGraph()
    expect(wrapper.text()).toContain('还没有关系边')
    wrapper.unmount()
  })

  it('空状态提供「去建角色卡」动作并发出 gotoCards 事件', async () => {
    const wrapper = mountGraph()
    const btn = wrapper.findAll('button').find((b) => b.text().includes('去建角色卡'))
    expect(btn).toBeTruthy()
    await btn!.trigger('click')
    expect(wrapper.emitted('gotoCards')).toHaveLength(1)
    wrapper.unmount()
  })

  it('有角色但没有关系边时仍渲染节点并提示补关系', () => {
    const wrapper = mountGraph({ nodes })
    expect(wrapper.findAll('[data-node-id]')).toHaveLength(3)
    expect(wrapper.text()).toContain('还没有关系边')
    wrapper.unmount()
  })

  it('边按状态渲染，未来边不出现', () => {
    const wrapper = mountGraph({
      nodes,
      edges: [
        edge({ id: 1, state: 'active' }),
        edge({ id: 2, from: 10, to: 12, state: 'historical' }),
        edge({ id: 3, from: 11, to: 12, state: 'future' }),
      ],
    })
    expect(wrapper.findAll('[data-edge-id]')).toHaveLength(2)
    expect(wrapper.find('[data-edge-id="1"]').attributes('data-edge-state')).toBe('active')
    expect(wrapper.find('[data-edge-id="2"]').attributes('data-edge-state')).toBe('historical')
    wrapper.unmount()
  })

  it('失效边虚线，强度决定线宽', () => {
    const wrapper = mountGraph({
      nodes,
      edges: [edge({ id: 1, intensity: 9 }), edge({ id: 2, from: 10, to: 12, state: 'historical' })],
    })
    expect(wrapper.find('[data-edge-id="1"]').attributes('stroke-width')).toBe('3.95')
    expect(wrapper.find('[data-edge-id="2"]').attributes('stroke-dasharray')).toBeTruthy()
    wrapper.unmount()
  })

  it('未同步正典的角色加虚环', () => {
    const wrapper = mountGraph({ nodes })
    expect(wrapper.find('[data-node-id="11"]').attributes('data-synced')).toBe('false')
    expect(wrapper.find('[data-node-id="11"] circle').attributes('stroke-dasharray')).toBeTruthy()
    expect(wrapper.find('[data-node-id="10"]').attributes('data-synced')).toBe('true')
    wrapper.unmount()
  })

  it('点击节点发出角色 ID', async () => {
    const wrapper = mountGraph({ nodes, edges: [edge()] })
    await wrapper.find('[data-node-id="11"]').trigger('click')
    expect(wrapper.emitted('select')).toEqual([[11]])
    wrapper.unmount()
  })

  it('聚焦时非一跳节点和边淡化', () => {
    const wrapper = mountGraph({
      nodes,
      edges: [edge({ id: 1 }), edge({ id: 2, from: 11, to: 12 })],
      highlightIds: [10, 11],
    })
    expect(wrapper.find('[data-node-id="12"]').classes()).toContain('relation-dim')
    expect(wrapper.find('[data-node-id="10"]').classes()).not.toContain('relation-dim')
    expect(wrapper.find('[data-edge-id="2"]').classes()).toContain('relation-dim')
    wrapper.unmount()
  })

  it('缩放按钮改变画布 scale', async () => {
    const wrapper = mountGraph({ nodes, edges: [edge()] })
    await wrapper.find('[aria-label="放大"]').trigger('click')
    expect(wrapper.find('[data-graph-canvas]').attributes('transform')).toContain('scale(1.2)')
    wrapper.unmount()
  })

  it('冲突角色显示朱砂脉冲环，点击环发出 review 而非 select', async () => {
    const wrapper = mountGraph({ nodes, edges: [edge()], conflictIds: [10] })
    const node = wrapper.find('[data-node-id="10"]')
    expect(node.attributes('data-conflict')).toBe('true')
    const ring = wrapper.find('[data-node-id="10"] [data-conflict-ring]')
    expect(ring.exists()).toBe(true)
    await ring.trigger('click')
    expect(wrapper.emitted('review')).toEqual([[10]])
    expect(wrapper.emitted('select')).toBeUndefined()
    wrapper.unmount()
  })

  it('无冲突角色不渲染脉冲环', () => {
    const wrapper = mountGraph({ nodes, edges: [edge()] })
    expect(wrapper.find('[data-conflict-ring]').exists()).toBe(false)
    wrapper.unmount()
  })
})
