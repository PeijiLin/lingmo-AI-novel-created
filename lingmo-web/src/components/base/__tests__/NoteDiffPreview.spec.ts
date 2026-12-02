import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import NoteDiffPreview from '../NoteDiffPreview.vue'

describe('NoteDiffPreview 朱批对照（QA #02）', () => {
  it('并排展示当前内容与 AI 建议，含字数统计', () => {
    const wrapper = mount(NoteDiffPreview, {
      props: { currentLabel: '本章末尾', currentText: '雨停了。', newLabel: '续写稿（新增）', newText: '她收起伞。' },
    })
    expect(wrapper.text()).toContain('本章末尾')
    expect(wrapper.text()).toContain('续写稿（新增）')
    expect(wrapper.text()).toContain('雨停了。')
    expect(wrapper.text()).toContain('她收起伞。')
    expect(wrapper.text()).toContain('当前 4 字')
    expect(wrapper.text()).toContain('建议 5 字')
    wrapper.unmount()
  })

  it('长文默认截断并提供「展开全文」', async () => {
    const long = '墨'.repeat(500)
    const wrapper = mount(NoteDiffPreview, {
      props: { currentText: long, newText: `${long}尾` },
    })
    expect(wrapper.text()).not.toContain(`${long}尾`)
    await wrapper.find('button').trigger('click')
    expect(wrapper.text()).toContain(`${long}尾`)
    wrapper.unmount()
  })

  it('空内容显示占位而不是塌掉', () => {
    const wrapper = mount(NoteDiffPreview, { props: { currentText: '', newText: '' } })
    expect(wrapper.text()).toContain('（空）')
    wrapper.unmount()
  })
})
