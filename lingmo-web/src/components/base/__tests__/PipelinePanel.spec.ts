import { flushPromises, mount } from '@vue/test-utils'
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

function mountPanel(overrides: Partial<AiRunState> = {}, revise = vi.fn().mockResolvedValue(true)) {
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
      revise,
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

describe('PipelinePanel 步骤轨迹入口', () => {
  it('无 agent 事件时不出现空面板入口', () => {
    const wrapper = mountPanel({ stages: [{ code: 'WRITING', status: 'STARTED', index: 1, total: 4 }] })
    expect(wrapper.find('[data-trace-entry-point]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('有 agent 事件时先显示最近 3 条紧凑笔路，展开后显示全部', async () => {
    const trace = [
      { key: 'STEP:PLAN:1', kind: 'STEP' as const, status: 'done' as const, nodeId: 'PLAN:1', step: 1 },
      { key: 'STAGE:WRITE:2', kind: 'STAGE' as const, status: 'done' as const, nodeId: 'WRITE', step: 2 },
      { key: 'TOOL:wiki.get:3', kind: 'TOOL' as const, status: 'done' as const, tool: 'wiki.get', step: 3 },
      { key: 'STEP:CRITIC:4', kind: 'STEP' as const, status: 'failed' as const, nodeId: 'CRITIC:1', step: 4, detail: '本步失败' },
    ]
    const wrapper = mountPanel({ stages: [{ code: 'CRITIC', status: 'STARTED', index: 2, total: 4 }], trace })
    const open = wrapper.find('[data-trace-open]')
    expect(open.exists()).toBe(true)
    expect(open.attributes('aria-expanded')).toBe('false')
    expect(open.text()).toContain('查看笔路 · 4 步')
    // 未展开时先给最近 3 条，避免长轨迹拥挤
    expect(wrapper.findAll('[data-trace-preview] [data-trace-entry]')).toHaveLength(3)

    await open.trigger('click')
    expect(open.attributes('aria-expanded')).toBe('true')
    expect(wrapper.find('[data-trace-preview]').exists()).toBe(false)
    expect(wrapper.findAll('[data-ink-trace] [data-trace-entry]')).toHaveLength(4)
    expect(wrapper.find('[data-ink-trace] [role="alert"]').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('PipelinePanel 作者判断（HITL）', () => {
  const review = {
    issues: [
      { severity: 'HIGH', problem: '季节与正典冲突', suggestion: '改为冬末' },
      { severity: 'MEDIUM', problem: '意象重复', suggestion: '保留首尾两处' },
    ],
  }

  it('真实审校结果生成选项，提交选择与补充后交给修订回调', async () => {
    const revise = vi.fn().mockResolvedValue(true)
    const wrapper = mountPanel({ review, taskId: 91 }, revise)

    expect(wrapper.find('[data-chapter-hitl]').exists()).toBe(true)
    await wrapper.find('[data-option-id="issue-0"]').trigger('click')
    await wrapper.find('[data-decision-supplement]').setValue('保留章尾铜铃')
    await wrapper.find('[data-decision-submit]').trigger('click')
    await flushPromises()

    expect(revise).toHaveBeenCalledWith(expect.stringContaining('季节与正典冲突'))
    expect(revise).toHaveBeenCalledWith(expect.stringContaining('保留章尾铜铃'))
    expect(wrapper.text()).toContain('新起一次')
    wrapper.unmount()
  })

  it('聊天框可直接提交作者判断，无审校结果时不显示空壳', async () => {
    const revise = vi.fn().mockResolvedValue(true)
    const wrapper = mountPanel({ review, taskId: 91 }, revise)
    await wrapper.find('[data-dialogue-input]').setValue('先压缩对话')
    await wrapper.find('[data-dialogue-send]').trigger('click')
    await flushPromises()
    expect(revise).toHaveBeenCalledWith('作者修订决定：先压缩对话')
    wrapper.unmount()

    const empty = mountPanel({ review: null })
    expect(empty.find('[data-chapter-hitl]').exists()).toBe(false)
    empty.unmount()
  })
})

describe('PipelinePanel 错误分类与降级重试（QA #06）', () => {
  it('限流错误显示建议等待时长', () => {
    const wrapper = mountPanel({ error: '429 Too Many Requests' })
    const err = wrapper.find('[data-pipeline-error]')
    expect(err.exists()).toBe(true)
    expect(err.text()).toContain('额度不足或请求过于频繁')
    expect(err.text()).toContain('建议等待约 60 秒')
    wrapper.unmount()
  })

  it('错误区作为实时播报', () => {
    const wrapper = mountPanel({ error: '429 Too Many Requests' })
    const err = wrapper.find('[data-pipeline-error]')
    expect(err.attributes('role')).toBe('alert')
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
        revise: vi.fn(),
      },
      global: {
        stubs: { PipelineScroll: true, ReviewInk: true, DraftCompare: true, VermilionNote: true },
      },
    })
    expect(wrapper.find('[data-fast-retry]').exists()).toBe(false)
    wrapper.unmount()
  })
})
