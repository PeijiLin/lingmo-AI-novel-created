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
const governance = vi.hoisted(() => ({ getReviewOverview: vi.fn() }))
const router = vi.hoisted(() => ({ push: vi.fn() }))

vi.mock('@/api/knowledge', () => knowledge)
vi.mock('@/api/wiki', () => wiki)
vi.mock('@/api/chapters', () => chapters)
vi.mock('@/api/governance', () => governance)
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
  governance.getReviewOverview.mockResolvedValue({
    counts: { conflict: 1, assertion: 1, safety: 0, unmet: 0 },
    conflict: [{ id: 1, characterId: 10, conflictKind: '年龄变更' }],
    assertion: [{ id: 2, characterId: 11, assertionType: '身份待证' }],
    safety: [],
    unmet: [],
  })
}

async function mountGraph() {
  stubApi()
  const wrapper = mount(GraphView, {
    global: {
      stubs: {
        AppShell: { template: '<div><slot /></div>' },
        ReviewSheet: {
          template: '<div data-review-sheet :data-open="String(open)" :data-initial-type="initialType" />',
          props: ['open', 'bookId', 'initialType'],
        },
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

  it('冲突角色显示脉冲环，点击进入人审抽屉的冲突页', async () => {
    const wrapper = await mountGraph()
    expect(wrapper.find('[data-node-id="10"]').attributes('data-conflict')).toBe('true')
    expect(wrapper.find('[data-node-id="11"]').attributes('data-conflict')).toBe('true')
    expect(wrapper.find('[data-node-id="10"] [data-conflict-ring]').exists()).toBe(true)
    await wrapper.find('[data-node-id="10"] [data-conflict-ring]').trigger('click')
    const sheet = wrapper.find('[data-review-sheet]')
    expect(sheet.attributes('data-open')).toBe('true')
    expect(sheet.attributes('data-initial-type')).toBe('conflict')
    wrapper.unmount()
  })

  it('角色抽屉里提供查看冲突入口', async () => {
    const wrapper = await mountGraph()
    await wrapper.find('[data-node-id="10"]').trigger('click')
    expect(wrapper.text()).toContain('查看冲突')
    await wrapper.find('[data-open-review]').trigger('click')
    expect(wrapper.find('[data-review-sheet]').attributes('data-open')).toBe('true')
    wrapper.unmount()
  })

  it('加载失败展示 InkError（role=alert）而非空态', async () => {
    stubApi()
    knowledge.listCharacterCards.mockRejectedValueOnce(new Error('boom'))
    const wrapper = mount(GraphView, {
      global: {
        stubs: {
          AppShell: { template: '<div><slot /></div>' },
          ReviewSheet: { template: '<div />', props: ['open', 'bookId', 'initialType'] },
          Sheet: { template: '<div><slot /></div>', props: ['open'] },
        },
      },
    })
    await flushPromises()
    const errorBox = wrapper.find('[data-ink-error]')
    expect(errorBox.exists()).toBe(true)
    expect(errorBox.attributes('role')).toBe('alert')
    expect(wrapper.text()).toContain('关系谱加载失败')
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
          ReviewSheet: {
          template: '<div data-review-sheet :data-open="String(open)" :data-initial-type="initialType" />',
          props: ['open', 'bookId', 'initialType'],
        },
        Sheet: { template: '<div><slot /></div>', props: ['open'] },
        },
      },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('还没有关系边')
    wrapper.unmount()
  })
})
