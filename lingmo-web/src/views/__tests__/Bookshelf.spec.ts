import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

async function openCardMenu(wrapper: ReturnType<typeof mount>, bookName: string) {
  const trigger = wrapper.get(`[data-book-card-menu][aria-label="更多操作 ${bookName}"]`)
  await trigger.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  return Array.from(document.body.querySelectorAll('[role="menuitem"]')) as HTMLElement[]
}

function findMenuItem(items: HTMLElement[], label: string): HTMLElement {
  const item = items.find((el) => el.textContent?.includes(label))
  if (!item) throw new Error(`未找到菜单项「${label}」`)
  return item
}

const shelf = vi.hoisted(() => ({ listShelfBooks: vi.fn(), removeFromBookshelf: vi.fn() }))
const progressApi = vi.hoisted(() => ({ listMyBookProgress: vi.fn() }))
const booksApi = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
const routerPush = vi.hoisted(() => vi.fn())
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/api/shelf', () => shelf)
vi.mock('@/api/progress', () => progressApi)
vi.mock('@/api/books', () => booksApi)
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
  RouterLink: {
    props: ['to'],
    template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
  },
}))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import Bookshelf from '../Bookshelf.vue'

describe('Bookshelf 书架状态', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    shelf.listShelfBooks.mockResolvedValue({ records: [] })
    shelf.removeFromBookshelf.mockResolvedValue(undefined)
    progressApi.listMyBookProgress.mockResolvedValue([])
    booksApi.getBookInfo.mockImplementation((id: number) => Promise.resolve({ id, bookName: `书${id}` }))
  })
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('书架为空但有本地进度时显示继续阅读区（不再把在读藏起来）', async () => {
    localStorage.setItem('guest:novel_read_progress', JSON.stringify({ 3: 120 }))
    booksApi.getBookInfo.mockResolvedValue({ id: 3, bookName: '残卷' })
    const wrapper = mount(Bookshelf, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('继续阅读')
    expect(wrapper.text()).toContain('残卷')
    expect(wrapper.text()).toContain('在读 1 本')
    expect(wrapper.text()).toContain('书架上还没有书')
    wrapper.unmount()
  })

  it('云端进度渲染到继续阅读并直达阅读器对应章节', async () => {
    progressApi.listMyBookProgress.mockResolvedValue([
      { bookId: 6, bookName: '雾中灯塔', chapterId: 31, chapterName: '雾里的名字', chapterNum: 2, finishedAt: null, updatedAt: 2000 },
    ])
    const wrapper = mount(Bookshelf, {
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('雾中灯塔')
    expect(wrapper.text()).toContain('雾里的名字')
    await wrapper.findAll('button').find((b) => b.text().includes('继续阅读'))!.trigger('click')
    expect(routerPush).toHaveBeenCalledWith('/reader/6?chapterId=31')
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
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('墨卷')

    const items = await openCardMenu(wrapper, '墨卷')
    findMenuItem(items, '移出书架').click()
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
      attachTo: document.body,
      global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
    })
    await flushPromises()

    const items = await openCardMenu(wrapper, '墨卷')
    findMenuItem(items, '移出书架').click()
    await flushPromises()

    expect(wrapper.text()).toContain('墨卷')
    expect(toast.error).toHaveBeenCalledWith('移出书架失败', '网络断开')
    wrapper.unmount()
  })
})
