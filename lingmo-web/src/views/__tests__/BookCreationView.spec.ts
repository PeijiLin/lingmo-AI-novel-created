import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
const wholeBook = vi.hoisted(() => ({ listBookRuns: vi.fn() }))
vi.mock('@/api/books', () => books)
vi.mock('@/api/wholeBook', () => wholeBook)
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import BookCreationView from '../BookCreationView.vue'

describe('BookCreationView · A6 整书创作工作室', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    books.getBookInfo.mockResolvedValue({ id: 8, bookName: '长夜孤城', bookDesc: '一段想说的话' })
    wholeBook.listBookRuns.mockResolvedValue([])
  })

  it('加载作品并切换规划/导演工作区', async () => {
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(books.getBookInfo).toHaveBeenCalledWith(8)
    expect(wrapper.text()).toContain('长夜孤城')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(true)

    await wrapper.find('[data-tab="director"]').trigger('click')

    expect(wrapper.find('[data-director-stub]').isVisible()).toBe(true)
    wrapper.unmount()
  })

  it('整书功能未启用（404）时显式提示而不是空白面板', async () => {
    wholeBook.listBookRuns.mockRejectedValue(Object.assign(new Error('请求失败'), { status: 404 }))
    const wrapper = mount(BookCreationView, {
      props: { id: '8' },
      global: {
        stubs: {
          WholeBookPanel: { template: '<div data-plan-stub />' },
          DirectorConsole: { template: '<div data-director-stub />' },
          RouterLink: { template: '<a><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('整书创作功能尚未启用')
    expect(wrapper.find('[data-plan-stub]').exists()).toBe(false)
    wrapper.unmount()
  })
})
