import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('@/api/knowledge', () => ({
  listCharacterCards: vi.fn().mockResolvedValue([]),
  listCharacterRelationships: vi.fn().mockResolvedValue([]),
  listKbSources: vi.fn().mockResolvedValue([]),
  pageKnowledgeBase: vi.fn().mockResolvedValue({ records: [], total: 0 }),
  queryKbCapability: vi.fn().mockResolvedValue({ embeddingConfigured: true }),
  createCharacterCard: vi.fn(),
  updateCharacterCard: vi.fn(),
  deleteCharacterCard: vi.fn(),
  addKnowledgeBase: vi.fn(),
  removeKbSource: vi.fn(),
  uploadKbContent: vi.fn(),
}))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '26' } }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import KnowledgeBaseView from '../KnowledgeBaseView.vue'

function mountKb() {
  return mount(KnowledgeBaseView, {
    global: {
      stubs: {
        AppShell: { template: '<div><slot /></div>' },
        WikiPanel: { template: '<div data-wiki-panel />' },
        GraphPanel: { template: '<div data-graph-panel />' },
      },
    },
  })
}

describe('KnowledgeBaseView · T10 单入口页签', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('呈现角色卡/世界观素材/正典/关系谱四页签且不再有跳页按钮', async () => {
    const wrapper = mountKb()
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('角色卡')
    expect(text).toContain('世界观素材')
    expect(text).toContain('正典')
    expect(text).toContain('关系谱')
    expect(text).not.toContain('Wiki 正典')
    wrapper.unmount()
  })

  it('切到正典页签内嵌 WikiPanel、关系谱页签内嵌 GraphPanel', async () => {
    const wrapper = mountKb()
    await flushPromises()
    const vm = wrapper.vm as unknown as { activeKbTab: string }

    vm.activeKbTab = 'wiki'
    await flushPromises()
    expect(wrapper.find('[data-wiki-panel]').exists()).toBe(true)

    vm.activeKbTab = 'graph'
    await flushPromises()
    expect(wrapper.find('[data-graph-panel]').exists()).toBe(true)
    wrapper.unmount()
  })
})
