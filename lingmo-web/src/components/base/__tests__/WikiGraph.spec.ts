import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import WikiGraph from '../WikiGraph.vue'

describe('WikiGraph · 图谱渲染', () => {
  it('空数据展示引导而不是空白画布', () => {
    const wrapper = mount(WikiGraph, { props: { data: { nodes: [], edges: [] } } })
    expect(wrapper.text()).toContain('还没有正典页')
    wrapper.unmount()
  })

  it('超过 80 个节点时按类型聚合为类型节点', () => {
    const nodes = Array.from({ length: 81 }, (_, i) => ({
      id: i + 1,
      pageId: i + 1,
      title: `页${i}`,
      entityType: i % 2 === 0 ? 'LOCATION' : 'CHARACTER',
    }))
    const wrapper = mount(WikiGraph, { props: { data: { nodes, edges: [] } } })
    expect(wrapper.text()).toContain('按类型聚合')
    expect(wrapper.findAll('svg [data-node-id]')).toHaveLength(2)
    wrapper.unmount()
  })

  it('80 个节点不聚合，点击节点发出 select', async () => {
    const nodes = Array.from({ length: 80 }, (_, i) => ({
      id: i + 1,
      pageId: i + 1,
      title: `页${i}`,
      entityType: 'LOCATION',
    }))
    const wrapper = mount(WikiGraph, { props: { data: { nodes, edges: [] } } })
    expect(wrapper.text()).not.toContain('按类型聚合')
    expect(wrapper.findAll('svg [data-node-id]')).toHaveLength(80)
    await wrapper.findAll('svg [data-node-id]')[0].trigger('click')
    expect(wrapper.emitted('select')).toEqual([[1]])
    wrapper.unmount()
  })

  it('全景模式与中心模式切换不报错', async () => {
    const wrapper = mount(WikiGraph, {
      props: {
        data: {
          nodes: [
            { id: 1, pageId: 1, title: '沈砚', entityType: 'CHARACTER' },
            { id: 2, pageId: 2, title: '青云山', entityType: 'LOCATION' },
          ],
          edges: [{ from: 1, to: 2, relationType: 'ALLY', source: 'WIKI' }],
        },
        centerId: 1,
      },
    })
    await wrapper.findAll('button').find((b) => b.text() === '全景')?.trigger('click')
    expect(wrapper.findAll('svg [data-node-id]')).toHaveLength(2)
    wrapper.unmount()
  })
})
