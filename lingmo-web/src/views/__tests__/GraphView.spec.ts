import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const knowledge = vi.hoisted(() => ({
  listCharacterCards: vi.fn(),
  listCharacterRelationships: vi.fn(),
}))
const wiki = vi.hoisted(() => ({
  listWikiPages: vi.fn(),
  listWikiAnchors: vi.fn(),
}))
const chapters = vi.hoisted(() => ({ pageChapterDrafts: vi.fn() }))
const router = vi.hoisted(() => ({ push: vi.fn() }))

vi.mock('@/api/knowledge', () => knowledge)
vi.mock('@/api/wiki', () => wiki)
vi.mock('@/api/chapters', () => chapters)
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { bookId: '1' }, query: {} }),
  useRouter: () => router,
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import GraphView from '../GraphView.vue'

const cards = [
  { id: 10, name: '李三', gender: '男', age: 22, occupation: '剑客' },
  { id: 11, name: '王五', gender: '男', age: 24, occupation: '书生' },
]
const relations = [
  {
    id: 1,
    fromCharacterId: 10,
    toCharacterId: 11,
    relationshipType: '师徒',
    description: '亦师亦友',
    chapterFrom: 1,
    chapterTo: 3,
    intensity: 8,
  },
]

function stubApi() {
  knowledge.listCharacterCards.mockResolvedValue(cards)
  knowledge.listCharacterRelationships.mockResolvedValue(relations)
  wiki.listWikiPages.mockResolvedValue([
    { id: 100, entityType: 'CHARACTER', entityId: 10, status: 'CANON', title: '李三' },
  ])
  wiki.listWikiAnchors.mockResolvedValue([
    { id: 1, pageId: 100, chapterNum: 2, sourceId: 20, quote: '初次相逢' },
  ])
  chapters.pageChapterDrafts.mockResolvedValue({
    records: Array.from({ length: 5 }, (_, i) => ({ id: i + 1, number: i + 1 })),
    total: 5,
  })
}

async function mountGraph() {
  stubApi()
  const wrapper = mount(GraphView, {
    global: {
      stubs: {
        AppShell: { template: '<div><slot /></div>' },
        Sheet: { template: '<div><slot /></div>', props: ['open'] },
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('GraphView · 章节滑杆', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('滑杆上限取章节数与关系区间最大值，默认落在该章', async () => {
    const wrapper = await mountGraph()
    const slider = wrapper.find('[data-chapter-slider]')
    expect(slider.attributes('max')).toBe('5')
    expect((slider.element as HTMLInputElement).value).toBe('5')
    expect(wrapper.text()).toContain('第 5 章')
    wrapper.unmount()
  })

  it('滑杆改变边的章节状态：5 章为历史，2 章为当前', async () => {
    const wrapper = await mountGraph()
    expect(wrapper.find('[data-edge-id="1"]').attributes('data-edge-state')).toBe('historical')

    const slider = wrapper.find('[data-chapter-slider]')
    await slider.setValue('2')
    expect(wrapper.find('[data-edge-id="1"]').attributes('data-edge-state')).toBe('active')
    wrapper.unmount()
  })

  it('点节点聚焦一跳并懒加载正典页依据', async () => {
    const wrapper = await mountGraph()
    await wrapper.find('[data-node-id="10"]').trigger('click')
    expect(wrapper.find('[data-node-id="11"]').classes()).not.toContain('relation-dim')
    expect(wrapper.find('[data-node-id="12"]').exists()).toBe(false)
    expect(wiki.listWikiAnchors).toHaveBeenCalledWith(100)
    expect(wrapper.text()).toContain('初次相逢')
    wrapper.unmount()
  })

  it('没有关系边时展示空状态文案', async () => {
    knowledge.listCharacterCards.mockResolvedValue(cards)
    knowledge.listCharacterRelationships.mockResolvedValue([])
    wiki.listWikiPages.mockResolvedValue([])
    wiki.listWikiAnchors.mockResolvedValue([])
    chapters.pageChapterDrafts.mockResolvedValue({ records: [], total: 0 })
    const wrapper = mount(GraphView, {
      global: {
        stubs: {
          AppShell: { template: '<div><slot /></div>' },
          Sheet: { template: '<div><slot /></div>', props: ['open'] },
        },
      },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('还没有关系边')
    wrapper.unmount()
  })
})
