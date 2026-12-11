import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const shelf = vi.hoisted(() => ({ listShelfBooks: vi.fn(), removeFromBookshelf: vi.fn() }))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/api/shelf', () => shelf)
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import Bookshelf from '../Bookshelf.vue'

describe('Bookshelf 书架状态', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    shelf.listShelfBooks.mockResolvedValue({ records: [] })
    shelf.removeFromBookshelf.mockResolvedValue(undefined)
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

  it('点击移出后调接口并把书从列表中剔除', async () => {
    shelf.listShelfBooks.mockResolvedValue({
      records: [
        { id: 1, bookName: '墨卷' },
        { id: 2, bookName: '雾港' },
      ],
    })
    const wrapper = mount(Bookshelf, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('墨卷')

    await wrapper.get('[aria-label="移出书架 墨卷"]').trigger('click')
    await flushPromises()

    expect(shelf.removeFromBookshelf).toHaveBeenCalledExactlyOnceWith(1)
    expect(wrapper.text()).not.toContain('墨卷')
    expect(wrapper.text()).toContain('雾港')
    expect(toast.success).toHaveBeenCalledWith('已移出书架')
    wrapper.unmount()
  })

  it('移出失败时保留列表项并提示错误', async () => {
    shelf.listShelfBooks.mockResolvedValue({ records: [{ id: 1, bookName: '墨卷' }] })
    shelf.removeFromBookshelf.mockRejectedValue(new Error('网络断开'))
    const wrapper = mount(Bookshelf, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    await wrapper.get('[aria-label="移出书架 墨卷"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('墨卷')
    expect(toast.error).toHaveBeenCalledWith('移出书架失败', '网络断开')
    wrapper.unmount()
  })
})
