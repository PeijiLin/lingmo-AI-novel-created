import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const shelf = vi.hoisted(() => ({ listShelfBooks: vi.fn() }))
vi.mock('@/api/shelf', () => shelf)
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import Bookshelf from '../Bookshelf.vue'

describe('Bookshelf 书架状态', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    shelf.listShelfBooks.mockResolvedValue({ records: [] })
  })

  it('书架为空时不显示本地残留的“在读”计数', async () => {
    localStorage.setItem('novel_read_progress', JSON.stringify({ 3: 120 }))
    const wrapper = mount(Bookshelf, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).not.toContain('在读')
    expect(wrapper.text()).toContain('书架上还没有书')
    wrapper.unmount()
  })
})
