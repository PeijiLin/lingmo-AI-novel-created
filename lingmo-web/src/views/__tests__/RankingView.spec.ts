import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const booksApi = vi.hoisted(() => ({ listRanking: vi.fn(), listCategories: vi.fn() }))
const routerPush = vi.hoisted(() => vi.fn())
vi.mock('@/api/books', () => booksApi)
vi.mock('vue-router', () => ({ useRouter: () => ({ push: routerPush }) }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import RankingView from '../RankingView.vue'

function mountRanking() {
  return mount(RankingView, {
    global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
  })
}

describe('RankingView · T9 分榜', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    booksApi.listCategories.mockResolvedValue({
      男频: [{ id: 10, categoryName: '玄幻' }],
      女频: [{ id: 20, categoryName: '古代言情' }],
    })
    booksApi.listRanking.mockResolvedValue([])
  })

  it('默认加载总榜（limit 20 / TOTAL / 不限分类）', async () => {
    const wrapper = mountRanking()
    await flushPromises()
    expect(booksApi.listRanking).toHaveBeenCalledWith(20, 'TOTAL', undefined)
    expect(wrapper.text()).toContain('暂无上榜作品')
    wrapper.unmount()
  })

  it('切到周榜后按 WEEK 重新拉取，行内优先展示窗口阅读量', async () => {
    booksApi.listRanking.mockResolvedValue([
      { id: 1, bookName: '雾中灯塔', authorName: 'qa', visitCount: 100, periodVisits: 9 },
    ])
    const wrapper = mountRanking()
    await flushPromises()
    await wrapper.findAll('button').find((b) => b.text().trim() === '周榜')!.trigger('click')
    await flushPromises()
    expect(booksApi.listRanking).toHaveBeenLastCalledWith(20, 'WEEK', undefined)
    expect(wrapper.text()).toContain('雾中灯塔')
    expect(wrapper.text()).toContain('9')
    wrapper.unmount()
  })

  it('选择分类后按 categoryId 拉取', async () => {
    const wrapper = mountRanking()
    await flushPromises()
    await wrapper.get('select[aria-label="榜单分类"]').setValue('10')
    await flushPromises()
    expect(booksApi.listRanking).toHaveBeenLastCalledWith(20, 'TOTAL', 10)
    wrapper.unmount()
  })
})
