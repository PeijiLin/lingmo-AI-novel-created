import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StudioReaderPreview from '../StudioReaderPreview.vue'

const content = '第一段正文。\n\n第二段正文。<button class="cite">引用</button>'

describe('StudioReaderPreview · 读者视角', () => {
  it('只渲染纯文本段落，不输出引用角标等作者侧标记', () => {
    const wrapper = mount(StudioReaderPreview, {
      props: { open: true, title: '渡船', ordinal: 4, content },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-reader-preview]').exists()).toBe(true)
    const body = wrapper.find('[data-reader-preview-body]')
    expect(body.text()).toContain('第一段正文。')
    expect(body.text()).toContain('第二段正文。')
    expect(body.find('.cite').exists()).toBe(false)
    expect(wrapper.findAll('.reader-paragraph')).toHaveLength(2)
    wrapper.unmount()
  })

  it('Esc 与关闭按钮都会派发 close，关闭时不渲染弹窗', async () => {
    const wrapper = mount(StudioReaderPreview, {
      props: { open: true, title: '渡船', ordinal: 4, content },
      attachTo: document.body,
    })

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await wrapper.vm.$nextTick()
    expect(wrapper.emitted('close')).toHaveLength(1)

    await wrapper.find('[data-reader-preview-close]').trigger('click')
    expect(wrapper.emitted('close')).toHaveLength(2)

    await wrapper.setProps({ open: false })
    expect(wrapper.find('[data-reader-preview]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('空正文给出占位而不是空白弹窗', () => {
    const wrapper = mount(StudioReaderPreview, {
      props: { open: true, title: '渡船', ordinal: 4, content: '' },
    })
    expect(wrapper.find('[data-reader-preview-body]').text()).toContain('本章暂无正文。')
    wrapper.unmount()
  })
})
