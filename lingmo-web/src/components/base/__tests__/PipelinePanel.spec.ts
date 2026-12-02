import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'

vi.mock('@/api/pipeline', () => ({
  queryDrafts: vi.fn().mockResolvedValue({ drafts: [], winner: null }),
}))

import PipelinePanel from '../PipelinePanel.vue'
import type { AiRunState } from '@/composables/useAiCreation'

function stateWith(overrides: Partial<AiRunState>): AiRunState {
  return {
    running: false,
    action: '续写',
    mode: 'STANDARD',
    channel: 'sync',
    stages: [],
    currentStage: null,
    streamText: '',
    usage: null,
    degraded: false,
    error: null,
    taskId: null,
    taskStatus: null,
    aborted: false,
    review: null,
    ...overrides,
  }
}

function mountPanel(overrides: Partial<AiRunState> = {}) {
  return mount(PipelinePanel, {
    props: {
      state: stateWith({
        // 失败后 stages 非空（运行过至少一个阶段），错误区才会渲染
        stages: [{ code: 'WRITING', status: 'FAILED', index: 2, total: 4 }],
        ...overrides,
      }),
      hasSelection: false,
      mode: 'STANDARD',
      maxRewriteRounds: '2',
      channel: 'sync',
      action: '续写',
      targetWordCount: '',
      pov: '',
    },
    global: {
      stubs: {
        PipelineScroll: true,
        ReviewInk: true,
        DraftCompare: true,
        VermilionNote: true,
      },
    },
  })
}

describe('PipelinePanel 错误分类与降级重试（QA #06）', () => {
  it('限流错误显示建议等待时长', () => {
    const wrapper = mountPanel({ error: '429 Too Many Requests' })
    const err = wrapper.find('[data-pipeline-error]')
    expect(err.exists()).toBe(true)
    expect(err.text()).toContain('额度不足或请求过于频繁')
    expect(err.text()).toContain('建议等待约 60 秒')
    wrapper.unmount()
  })

  it('限流/超时错误且非 FAST 档时提供「降级 FAST 重试」并发送 FAST', async () => {
    const wrapper = mountPanel({ error: 'request timed out' })
    const fast = wrapper.find('[data-fast-retry]')
    expect(fast.exists()).toBe(true)

    await fast.trigger('click')
    expect(wrapper.emitted('run')).toEqual([['续写', 'FAST']])
    wrapper.unmount()
  })

  it('普通重试不带强制档位', async () => {
    const wrapper = mountPanel({ error: 'request timed out' })
    const buttons = wrapper.findAll('button').filter((b) => b.text().includes('重试'))
    await buttons[0].trigger('click')
    expect(wrapper.emitted('run')).toEqual([['续写']])
    wrapper.unmount()
  })

  it('鉴权类错误不提供降级 FAST（重试无意义时只保留文案）', () => {
    const wrapper = mountPanel({ error: 'Invalid API key provided' })
    expect(wrapper.find('[data-fast-retry]').exists()).toBe(false)
    expect(wrapper.find('[data-pipeline-error]').text()).toContain('管理员')
    wrapper.unmount()
  })

  it('审校动作不做 FAST 降档（深度审校强制 REFINED+）', () => {
    const wrapper = mount(PipelinePanel, {
      props: {
        state: stateWith({
          error: '429 Too Many Requests',
          stages: [{ code: 'WRITING', status: 'FAILED', index: 2, total: 4 }],
        }),
        hasSelection: false,
        mode: 'REFINED',
        maxRewriteRounds: '2',
        channel: 'sync',
        action: '审校',
        targetWordCount: '',
        pov: '',
      },
      global: {
        stubs: { PipelineScroll: true, ReviewInk: true, DraftCompare: true, VermilionNote: true },
      },
    })
    expect(wrapper.find('[data-fast-retry]').exists()).toBe(false)
    wrapper.unmount()
  })
})
