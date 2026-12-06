import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
vi.mock('@/api/books', () => books)
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import BookCreationView from '../BookCreationView.vue'

describe('BookCreationView · A6 整书创作工作室', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    books.getBookInfo.mockResolvedValue({ id: 8, bookName: '长夜孤城', bookDesc: '一段想说的话' })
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
})
