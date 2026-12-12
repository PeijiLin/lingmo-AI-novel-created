import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const govApi = vi.hoisted(() => ({
  getCostSummary: vi.fn(),
  exportCostCsv: vi.fn(),
  listExemptions: vi.fn(),
  listDueExemptions: vi.fn(),
  listRuleCatalog: vi.fn(),
  addExemption: vi.fn(),
  reviewExemption: vi.fn(),
  revokeExemption: vi.fn(),
  getReviewOverview: vi.fn(),
  listReviewItems: vi.fn(),
  resolveReviewItem: vi.fn(),
}))
vi.mock('@/api/governance', () => govApi)
vi.mock('@/api/books', () => ({
  getBookInfo: vi.fn().mockResolvedValue({ id: 26, bookName: '短章测试书' }),
}))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '26' } }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import GovernanceView from '../GovernanceView.vue'

function mountGovernance() {
  return mount(GovernanceView, {
    props: { id: '26' },
    global: { stubs: { AppShell: { template: '<div><slot /></div>' } } },
  })
}

async function openRulesTab(wrapper: ReturnType<typeof mountGovernance>) {
  await flushPromises()
  // reka Tabs 在 jsdom 里指针激活不可靠（仓内一致做法：直接驱动组件状态切页）
  ;(wrapper.vm as unknown as { activeTab: string }).activeTab = 'rules'
  await flushPromises()
}

describe('GovernanceView · T14 规则下拉', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    govApi.getCostSummary.mockResolvedValue([])
    govApi.listExemptions.mockResolvedValue([])
    govApi.listDueExemptions.mockResolvedValue([])
    govApi.addExemption.mockResolvedValue(true)
    govApi.listRuleCatalog.mockResolvedValue([
      { id: 'RC-W1', description: '角色性别称谓与正典页冲突', severity: 'MEDIUM', stages: ['DRAFT'] },
      { id: 'RC-01', description: '示例规则', severity: 'HIGH', stages: ['OUTLINE'] },
    ])
  })

  it('规则 ID 从目录下拉选择，登记时提交所选规则', async () => {
    const wrapper = mountGovernance()
    await openRulesTab(wrapper)

    const select = wrapper.get('select[aria-label="规则"]')
    expect(select.text()).toContain('RC-W1')
    expect(select.text()).toContain('角色性别称谓与正典页冲突')
    await select.setValue('RC-W1')
    await wrapper.get('input[placeholder*="误报"]').setValue('确认为误报')
    await wrapper.findAll('button').find((b) => b.text().includes('登记'))!.trigger('click')
    await flushPromises()

    expect(govApi.addExemption).toHaveBeenCalledWith(
      expect.objectContaining({ bookId: 26, ruleId: 'RC-W1', reason: '确认为误报' }),
    )
    wrapper.unmount()
  })

  it('目录加载失败时回退手填规则 ID', async () => {
    govApi.listRuleCatalog.mockRejectedValue(new Error('网络断开'))
    const wrapper = mountGovernance()
    await openRulesTab(wrapper)

    expect(wrapper.find('input[placeholder*="RC-W1"]').exists()).toBe(true)
    wrapper.unmount()
  })
})
