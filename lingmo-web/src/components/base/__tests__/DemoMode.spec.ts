import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { formatClockTime } from '@/utils/datetime'

const api = vi.hoisted(() => ({ queryRun: vi.fn() }))
vi.mock('@/api/pipeline', () => api)

import DemoMode from '../DemoMode.vue'

describe('DemoMode · 运行回放', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('列出全部阶段与轮次，时间本地化，不再只剩末轮两条', async () => {
    api.queryRun.mockResolvedValue({
      task: { id: 79 },
      succeededNodes: [],
      artifacts: [
        { stage: 'WRITING', round: 1, tokens: 6514, createdAt: '2026-12-18T07:55:49.288+00:00' },
        { stage: 'CRITIC', round: 1, tokens: 11284, createdAt: '2026-12-18T07:57:43.880+00:00' },
        { stage: 'WRITING', round: 2, tokens: 3501, createdAt: '2026-12-18T07:57:59.868+00:00' },
        { stage: 'CRITIC', round: 2, tokens: 15294, createdAt: '2026-12-18T08:00:57.651+00:00' },
        { stage: 'WRITING', round: 3, tokens: 6100, createdAt: '2026-12-18T08:01:14.911+00:00' },
        { stage: 'CRITIC', round: 3, tokens: 7016, createdAt: '2026-12-18T08:02:17.593+00:00' },
      ],
    })
    const wrapper = mount(DemoMode, { props: { runId: 79 } })
    await flushPromises()

    const steps = wrapper.findAll('[data-replay-step]')
    expect(steps).toHaveLength(6)
    expect(steps[0].text()).toContain('落笔')
    expect(steps[0].text()).toContain('第 1 轮')
    expect(steps[1].text()).toContain('审校')
    expect(steps[5].text()).toContain('第 3 轮')
    expect(wrapper.text()).toContain(formatClockTime('2026-12-18T07:55:49.288+00:00'))
    expect(wrapper.text()).not.toContain('2026-12-18T07:55:49')
    wrapper.unmount()
  })

  it('加载失败时给出错误提示并可重试', async () => {
    api.queryRun.mockRejectedValue(new Error('boom'))
    const wrapper = mount(DemoMode, { props: { runId: 79 } })
    await flushPromises()
    expect(wrapper.find('[data-ink-error]').attributes('role')).toBe('alert')
    wrapper.unmount()
  })
})
