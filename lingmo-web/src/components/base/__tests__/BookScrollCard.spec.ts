import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import BookScrollCard from '../BookScrollCard.vue'

describe('BookScrollCard · 读完奖励', () => {
  it('默认不展示读完印与书签丝带', () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 1, bookName: '墨卷' } },
    })
    expect(wrapper.find('[data-finish-seal]').exists()).toBe(false)
    expect(wrapper.find('[data-bookmark-ribbon]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('读完后书封盖章并露出书签丝带', () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 1, bookName: '墨卷' }, finished: true },
    })
    expect(wrapper.find('[data-finish-seal]').text()).toBe('读完')
    expect(wrapper.find('[data-bookmark-ribbon]').exists()).toBe(true)
    wrapper.unmount()
  })
})
