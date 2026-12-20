import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import CreationShell from '../CreationShell.vue'

const slots = {
  left: '<div data-left>章目</div>',
  default: '<div data-main>稿纸</div>',
  right: '<div data-right>审校</div>',
  'mobile-nav': '<div data-nav>nav</div>',
}

describe('CreationShell · 移动端面板', () => {
  it('不传 mobilePanel 时保持旧行为：移动端只显示中栏', () => {
    const wrapper = mount(CreationShell, { slots })

    expect(wrapper.find('[data-shell-main]').classes()).not.toContain('hidden')
    expect(wrapper.find('[data-shell-left]').classes()).toContain('hidden')
    expect(wrapper.find('[data-creation-right-rail]').classes()).toContain('hidden')
    expect(wrapper.find('[data-nav]').exists()).toBe(true)
  })

  it('mobilePanel 单选显示对应面板', async () => {
    const wrapper = mount(CreationShell, { props: { mobilePanel: 'right' }, slots })

    expect(wrapper.find('[data-creation-right-rail]').classes()).toContain('flex')
    expect(wrapper.find('[data-shell-main]').classes()).toContain('hidden')
    expect(wrapper.find('[data-shell-left]').classes()).toContain('hidden')

    await wrapper.setProps({ mobilePanel: 'left' })
    expect(wrapper.find('[data-shell-left]').classes()).toContain('flex')
    expect(wrapper.find('[data-creation-right-rail]').classes()).toContain('hidden')
  })

  it('专注模式仍隐藏左右栏', () => {
    const wrapper = mount(CreationShell, { props: { focusMode: true }, slots })

    expect(wrapper.find('[data-shell-left]').exists()).toBe(false)
    expect(wrapper.find('[data-creation-right-rail]').exists()).toBe(false)
  })
})
