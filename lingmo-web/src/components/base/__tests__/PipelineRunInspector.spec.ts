import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ queryRun: vi.fn() }))
vi.mock('@/api/pipeline', () => api)

import PipelineRunInspector from '../PipelineRunInspector.vue'
import { formatDateTime } from '@/utils/datetime'

const SheetStub = {
  props: ['open'],
  template: '<div v-if="open"><slot /></div>',
}

function mountInspector() {
  return mount(PipelineRunInspector, {
    props: { open: true, runId: 7 },
    global: { stubs: { Sheet: SheetStub } },
  })
}

describe('PipelineRunInspector · 错误态', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('加载失败走 InkError 并可重试', async () => {
    api.queryRun.mockRejectedValue(new Error('boom'))
    const wrapper = mountInspector()
    await flushPromises()
    const errorBox = wrapper.find('[data-ink-error]')
    expect(errorBox.exists()).toBe(true)
    expect(errorBox.attributes('role')).toBe('alert')
    expect(wrapper.text()).toContain('运行详情加载失败')
    expect(wrapper.text()).toContain('重试')

    await errorBox.find('button').trigger('click')
    await flushPromises()
    expect(api.queryRun).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-ink-error]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('阶段产物时间按本地时间显示，不出现原始 UTC 串', async () => {
    const iso = '2026-12-18T07:55:49.288+00:00'
    api.queryRun.mockResolvedValue({
      task: { id: 79, mode: 'STANDARD', status: 'COMPLETED', totalTokens: 49709, elapsedMs: 492500 },
      succeededNodes: ['WRITING:1'],
      artifacts: [{ stage: 'WRITING', round: 1, tokens: 6514, createdAt: iso }],
    })
    const wrapper = mountInspector()
    await flushPromises()
    const table = wrapper.find('table')
    expect(table.text()).toContain(formatDateTime(iso))
    expect(table.text()).not.toContain('2026-12-18T07:55:49')
    wrapper.unmount()
  })
})
