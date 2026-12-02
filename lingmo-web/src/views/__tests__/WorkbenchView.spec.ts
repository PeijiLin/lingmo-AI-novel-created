import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({
  listAuthorBooks: vi.fn(),
  listCategories: vi.fn(),
  createBook: vi.fn(),
}))
vi.mock('@/api/books', () => books)
vi.mock('@/composables/useAuth', () => ({ useAuth: () => ({ store: { userId: 3 } }) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import WorkbenchView from '../WorkbenchView.vue'

describe('WorkbenchView 服务未启动错误态', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('连接失败时显示“服务连接中”而不是 HTTP 500', async () => {
    books.listAuthorBooks.mockRejectedValue(new TypeError('Failed to fetch'))
    books.listCategories.mockRejectedValue(new TypeError('Failed to fetch'))
    const wrapper = mount(WorkbenchView, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('服务连接中')
    expect(wrapper.text()).not.toContain('HTTP 500')
    wrapper.unmount()
  })
})
