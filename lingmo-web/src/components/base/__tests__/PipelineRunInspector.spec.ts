import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ queryRun: vi.fn() }))
vi.mock('@/api/pipeline', () => api)

import PipelineRunInspector from '../PipelineRunInspector.vue'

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
})
