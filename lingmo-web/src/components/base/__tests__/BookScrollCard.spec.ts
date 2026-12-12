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

  it('removable 时悬浮移出按钮发出 remove 且不触发 open', async () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 1, bookName: '墨卷' }, removable: true },
    })

    await wrapper.get('[aria-label="移出书架 墨卷"]').trigger('click')

    expect(wrapper.emitted('remove')).toEqual([[{ id: 1, bookName: '墨卷' }]])
    expect(wrapper.emitted('open')).toBeUndefined()
    wrapper.unmount()
  })

  it('默认不展示移出按钮', () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 1, bookName: '墨卷' } },
    })
    expect(wrapper.find('[aria-label="移出书架 墨卷"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('governable 时悬浮治理按钮发出 govern 且不触发 open', async () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 7, bookName: '墨卷' }, governable: true },
    })

    await wrapper.get('[aria-label="成本与治理 墨卷"]').trigger('click')

    expect(wrapper.emitted('govern')).toEqual([[{ id: 7, bookName: '墨卷' }]])
    expect(wrapper.emitted('open')).toBeUndefined()
    wrapper.unmount()
  })

  it('默认不展示治理按钮', () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 1, bookName: '墨卷' } },
    })
    expect(wrapper.find('[aria-label="成本与治理 墨卷"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('linkTo 时主体是锚点链接且操作按钮不在锚点内（可复制链接/新标签打开）', async () => {
    const wrapper = mount(BookScrollCard, {
      props: { book: { id: 7, bookName: '墨卷' }, linkTo: '/book/7', governable: true },
      global: {
        stubs: {
          RouterLink: {
            props: ['to'],
            template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
          },
        },
      },
    })

    const anchor = wrapper.find('a[href="/book/7"]')
    expect(anchor.exists()).toBe(true)
    const governBtn = wrapper.get('[aria-label="成本与治理 墨卷"]')
    expect(governBtn.element.closest('a')).toBeNull()

    await governBtn.trigger('click')
    expect(wrapper.emitted('govern')).toEqual([[{ id: 7, bookName: '墨卷' }]])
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
