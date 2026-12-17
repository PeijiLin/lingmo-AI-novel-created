import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  listCharacterCards: vi.fn(),
  listCharacterRelationships: vi.fn(),
  listKbSources: vi.fn(),
  pageKnowledgeBase: vi.fn(),
  queryKbCapability: vi.fn(),
  createCharacterCard: vi.fn(),
  updateCharacterCard: vi.fn(),
  deleteCharacterCard: vi.fn(),
  addKnowledgeBase: vi.fn(),
  removeKbSource: vi.fn(),
  uploadKbContent: vi.fn(),
}))
vi.mock('@/api/knowledge', () => api)
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '26' } }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}))
const toast = vi.hoisted(() => ({
  error: vi.fn(),
  success: vi.fn(),
  warning: vi.fn(),
  undo: vi.fn(),
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => toast,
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
    api.listCharacterCards.mockResolvedValue([])
    api.listCharacterRelationships.mockResolvedValue([])
    api.listKbSources.mockResolvedValue([])
    api.pageKnowledgeBase.mockResolvedValue({ records: [], total: 0 })
    api.queryKbCapability.mockResolvedValue({ embeddingConfigured: true })
    api.deleteCharacterCard.mockResolvedValue(undefined)
    api.removeKbSource.mockResolvedValue(undefined)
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

describe('KnowledgeBaseView · 删除先乐观移除，5 秒内可撤销', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.listCharacterCards.mockResolvedValue([{ id: 1, name: '李三' }])
    api.listCharacterRelationships.mockResolvedValue([])
    api.listKbSources.mockResolvedValue([{ id: 9, name: '世界观素材A', sourceKind: 'TEXT', status: 'READY' }])
    api.pageKnowledgeBase.mockResolvedValue({ records: [], total: 0 })
    api.queryKbCapability.mockResolvedValue({ embeddingConfigured: true })
    api.deleteCharacterCard.mockResolvedValue(undefined)
    api.removeKbSource.mockResolvedValue(undefined)
  })

  it('删除角色卡后立即从列表消失，撤销可恢复且不调用删除接口', async () => {
    const wrapper = mountKb()
    await flushPromises()
    expect(wrapper.text()).toContain('李三')

    await wrapper.find('button[aria-label="删除角色卡"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('李三')
    expect(api.deleteCharacterCard).not.toHaveBeenCalled()
    expect(toast.undo).toHaveBeenCalledTimes(1)

    const onUndo = toast.undo.mock.calls[0]![1] as () => void
    onUndo()
    await flushPromises()
    expect(wrapper.text()).toContain('李三')
    expect(api.deleteCharacterCard).not.toHaveBeenCalled()
    wrapper.unmount()
    expect(api.deleteCharacterCard).not.toHaveBeenCalled()
  })

  it('删除素材后撤销可恢复，且不会提交延迟删除', async () => {
    const wrapper = mountKb()
    await flushPromises()
    const vm = wrapper.vm as unknown as { activeKbTab: string }
    vm.activeKbTab = 'materials'
    await flushPromises()
    expect(wrapper.text()).toContain('世界观素材A')

    await wrapper.find('button[aria-label="删除素材 世界观素材A"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('世界观素材A')
    expect(api.removeKbSource).not.toHaveBeenCalled()

    const onUndo = toast.undo.mock.calls[0]![1] as () => void
    onUndo()
    await flushPromises()
    expect(wrapper.text()).toContain('世界观素材A')
    wrapper.unmount()
    expect(api.removeKbSource).not.toHaveBeenCalled()
  })

  it('页面卸载 / pagehide 时立即提交待删除项', async () => {
    const wrapper = mountKb()
    await flushPromises()

    await wrapper.find('button[aria-label="删除角色卡"]').trigger('click')
    window.dispatchEvent(new Event('pagehide'))
    await flushPromises()

    expect(api.deleteCharacterCard).toHaveBeenCalledWith(1)
    wrapper.unmount()
  })
})
