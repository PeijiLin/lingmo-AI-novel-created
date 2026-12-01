import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import AnnotationPopover from '../AnnotationPopover.vue'

describe('AnnotationPopover', () => {
  it('空选区不渲染', () => {
    const w = mount(AnnotationPopover, { props: { quote: '' } })
    expect(w.text()).not.toContain('朱批')
    w.unmount()
  })
  it('输入并保存 emit save', async () => {
    const w = mount(AnnotationPopover, { props: { quote: '甲' } })
    await w.find('textarea').setValue('批注内容')
    await w.find('button[data-save]').trigger('click')
    expect(w.emitted('save')).toEqual([['批注内容']])
    w.unmount()
  })
  it('Esc 取消 emit cancel', async () => {
    const w = mount(AnnotationPopover, { props: { quote: '甲' } })
    await w.trigger('keydown', { key: 'Escape' })
    expect(w.emitted('cancel')).toBeTruthy()
    w.unmount()
  })
})
