import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const booksApi = vi.hoisted(() => ({ getBookInfo: vi.fn() }))
const wikiApi = vi.hoisted(() => ({
  listWikiPages: vi.fn(),
  getWikiPage: vi.fn(),
  listWikiAnchors: vi.fn(),
  getWikiGraph: vi.fn(),
  bootstrapWiki: vi.fn(),
}))
const worldApi = vi.hoisted(() => ({ listWorldEvents: vi.fn() }))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
const auth = vi.hoisted(() => ({ store: { isLoggedIn: true } }))

vi.mock('@/api/books', () => booksApi)
vi.mock('@/api/wiki', () => wikiApi)
vi.mock('@/api/world', () => worldApi)
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))
vi.mock('@/composables/useAuth', () => ({ useAuth: () => auth }))

import WikiPanel from '../WikiPanel.vue'

async function mountPanel(owned: boolean) {
  booksApi.getBookInfo.mockResolvedValue({ id: 31, bookName: '测试书', owned })
  wikiApi.listWikiPages.mockResolvedValue([
    { id: 100, bookId: 31, entityType: 'LOCATION', title: '青云山', status: 'CANON', version: 1 },
  ])
  wikiApi.getWikiPage.mockResolvedValue({ page: { id: 100, attrs: {}, canonical: '设定' }, aliases: [] })
  wikiApi.listWikiAnchors.mockResolvedValue([])
  wikiApi.getWikiGraph.mockResolvedValue({ nodes: [], edges: [] })
  worldApi.listWorldEvents.mockResolvedValue([])
  const wrapper = mount(WikiPanel, {
    props: { bookId: 31 },
    global: {
      stubs: {
        WikiGraph: { template: '<div />' },
        EventTimeline: { template: '<div />' },
        Dialog: { template: '<div><slot /></div>' },
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('WikiPanel 写操作按归属显隐（DEF-14）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    auth.store.isLoggedIn = true
  })

  it('作者可见初始化/新建/编辑等写按钮', async () => {
    const wrapper = await mountPanel(true)
    expect(wrapper.text()).toContain('初始化正典')
    expect(wrapper.text()).toContain('新建设定页')
    expect(wrapper.text()).toContain('编辑')
    expect(wrapper.text()).toContain('废弃')
    wrapper.unmount()
  })

  it('非作者只见读视图，写按钮全部隐藏', async () => {
    const wrapper = await mountPanel(false)
    expect(wrapper.text()).not.toContain('初始化正典')
    expect(wrapper.text()).not.toContain('新建设定页')
    expect(wrapper.text()).not.toContain('编辑')
    expect(wrapper.text()).not.toContain('废弃')
    expect(wrapper.text()).not.toContain('保存别名')
    // 只读正文仍可见
    expect(wrapper.text()).toContain('青云山')
    wrapper.unmount()
  })

  it('初始化正典请求进行中禁用按钮且忽略重复点击', async () => {
    const wrapper = await mountPanel(true)
    let resolveBootstrap!: (value: { characterPages: number; worldRulePages: number; settingChunks: number }) => void
    wikiApi.bootstrapWiki.mockReturnValue(
      new Promise((resolve) => {
        resolveBootstrap = resolve
      }),
    )
    const button = wrapper.findAll('button').find((b) => b.text().includes('初始化正典'))
    expect(button).toBeTruthy()
    await button!.trigger('click')
    expect(wikiApi.bootstrapWiki).toHaveBeenCalledTimes(1)
    expect((button!.element as HTMLButtonElement).disabled).toBe(true)
    await button!.trigger('click')
    expect(wikiApi.bootstrapWiki).toHaveBeenCalledTimes(1)

    resolveBootstrap({ characterPages: 1, worldRulePages: 1, settingChunks: 2 })
    await flushPromises()
    expect((button!.element as HTMLButtonElement).disabled).toBe(false)
    wrapper.unmount()
  })
})
