import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import InkEmpty from '../InkEmpty.vue'

describe('InkEmpty', () => {
  it('渲染空状态文案与墨滴', () => {
    const wrapper = mount(InkEmpty, { props: { text: '还没有关系边' } })
    expect(wrapper.find('[data-ink-empty]').text()).toContain('还没有关系边')
    expect(wrapper.find('[data-ink-blot]').classes()).toContain('motion-ink-blot')
    wrapper.unmount()
  })
})
