import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import DecisionCard from '../DecisionCard.vue'

const OPTIONS = [
  { id: 'window', label: '改细节：从窗翻入', description: '保留悬念，只调整动作', recommended: true },
  { id: 'unlock', label: '改前章设定：门未上锁', description: '第 2 章改为虚掩' },
]

function optionRequest(overrides: Record<string, unknown> = {}) {
  return {
    id: 1,
    requestId: 'r-opt',
    runId: 31,
    originRole: 'DIRECTOR',
    requestType: 'QUESTION',
    question: '第 3 章门锁矛盾怎么改？',
    status: 'PENDING',
    version: 2,
    intro: '评审发现门锁矛盾，先不动笔。',
    options: OPTIONS,
    allowOther: true,
    createdAt: '2026-12-18T10:20:00Z',
    ...overrides,
  } as never
}

function legacyRequest(overrides: Record<string, unknown> = {}) {
  return {
    id: 1,
    requestId: 'r-free',
    runId: 31,
    originRole: 'DIRECTOR',
    requestType: 'QUESTION',
    question: '主角动机如何处理？',
    status: 'PENDING',
    version: 2,
    options: null,
    allowOther: true,
    createdAt: '2026-12-18T10:20:00Z',
    ...overrides,
  } as never
}

function rewriteRequest() {
  return {
    id: 1,
    requestId: 'r-rewrite',
    runId: 31,
    originRole: 'DIRECTOR',
    requestType: 'REWRITE_AUTHORIZATION',
    question: '是否授权重写第 2 章？',
    status: 'PENDING',
    version: 2,
    allowOther: true,
    createdAt: '2026-12-18T10:20:00Z',
  } as never
}

function proposal(overrides: Record<string, unknown> = {}) {
  return {
    id: 2,
    proposalId: 'p-1',
    runId: 31,
    basePlanId: 12,
    basePlanVersion: 3,
    diff: '{"chapters":[{"ordinal":12}]}',
    reason: '扩展一章收束伏笔',
    impact: '{"fromOrdinal":12}',
    status: 'PENDING',
    version: 1,
    createdAt: '2026-12-18T10:20:00Z',
    ...overrides,
  } as never
}

describe('DecisionCard · 通用决策卡', () => {
  it('渲染互斥选项与推荐标记；未选择禁用提交，选择后提交 optionId', async () => {
    const wrapper = mount(DecisionCard, { props: { request: optionRequest() } })
    const group = wrapper.find('[role="radiogroup"]')
    expect(group.attributes('aria-label')).toBe('第 3 章门锁矛盾怎么改？')
    const radios = wrapper.findAll('[role="radio"]')
    expect(radios).toHaveLength(3)
    expect(wrapper.find('[data-option-id="window"]').text()).toContain('推荐')
    expect(wrapper.find('[data-option-id="window"]').attributes('aria-checked')).toBe('false')
    expect(wrapper.find('[data-decision-submit]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-option-id="window"]').trigger('click')
    expect(wrapper.find('[data-option-id="window"]').attributes('aria-checked')).toBe('true')
    expect(wrapper.find('[data-decision-submit]').attributes('disabled')).toBeUndefined()

    await wrapper.find('[data-decision-submit]').trigger('click')
    expect(wrapper.emitted('submit')?.[0]?.[0]).toEqual({
      replyType: 'ANSWER',
      text: null,
      optionId: 'window',
    })
  })

  it('选择选项后可补充说明并随提交携带', async () => {
    const wrapper = mount(DecisionCard, { props: { request: optionRequest() } })
    await wrapper.find('[data-option-id="unlock"]').trigger('click')
    const supplement = wrapper.find('[data-decision-supplement]')
    await supplement.setValue('顺便补一句门轴生锈')
    await wrapper.find('[data-decision-submit]').trigger('click')

    expect(wrapper.emitted('submit')?.[0]?.[0]).toEqual({
      replyType: 'ANSWER',
      text: '顺便补一句门轴生锈',
      optionId: 'unlock',
    })
  })

  it('同一 requestId 的新审校问题出现时重置已选与补充说明', async () => {
    const wrapper = mount(DecisionCard, { props: { request: optionRequest() } })
    await wrapper.find('[data-option-id="window"]').trigger('click')
    await wrapper.find('[data-decision-supplement]').setValue('上一轮卡片的补充')

    await wrapper.setProps({
      request: optionRequest({ question: '新的审校问题：黄铜钥匙去向？' }),
    })

    expect(wrapper.find('[data-option-id="window"]').attributes('aria-checked')).toBe('false')
    expect((wrapper.find('[data-decision-supplement]').element as HTMLTextAreaElement).value).toBe('')
  })

  it('选择「其他…」时需填写说明并以 optionId=null 提交', async () => {
    const wrapper = mount(DecisionCard, { props: { request: optionRequest() } })
    await wrapper.find('[data-option-id="other"]').trigger('click')
    const supplement = wrapper.find('[data-decision-supplement]')
    expect(wrapper.find('[data-decision-submit]').attributes('disabled')).toBeDefined()
    await supplement.setValue('改成门被风吹开')
    await wrapper.find('[data-decision-submit]').trigger('click')

    expect(wrapper.emitted('submit')?.[0]?.[0]).toEqual({
      replyType: 'ANSWER',
      text: '改成门被风吹开',
      optionId: null,
    })
  })

  it('allowOther=false 时不渲染「其他…」', () => {
    const wrapper = mount(DecisionCard, { props: { request: optionRequest({ allowOther: false }) } })
    expect(wrapper.find('[data-option-id="other"]').exists()).toBe(false)
    expect(wrapper.findAll('[role="radio"]')).toHaveLength(2)
  })

  it('旧式无选项问询仍为自由文本，兼容既有钩子', async () => {
    const wrapper = mount(DecisionCard, { props: { request: legacyRequest() } })
    await wrapper.find('[data-author-answer]').setValue('保留悬念')
    await wrapper.find('[data-author-answer-submit]').trigger('click')

    expect(wrapper.emitted('submit')?.[0]?.[0]).toEqual({
      replyType: 'ANSWER',
      text: '保留悬念',
      optionId: null,
    })
  })

  it('重写授权提供同意/拒绝与可选备注', async () => {
    const wrapper = mount(DecisionCard, { props: { request: rewriteRequest() } })
    await wrapper.find('[data-rewrite-note]').setValue('只改冲突段')
    await wrapper.find('[data-author-approve]').trigger('click')

    expect(wrapper.emitted('submit')?.[0]?.[0]).toEqual({
      replyType: 'APPROVE',
      text: '只改冲突段',
      optionId: null,
    })
  })

  it('规划提案展示差异与备注，接受/拒绝 emit resolve', async () => {
    const wrapper = mount(DecisionCard, { props: { proposal: proposal() } })
    expect(wrapper.find('[data-pending-proposal]').text()).toContain('扩展一章收束伏笔')
    expect(wrapper.find('[data-proposal-diff]').text()).toContain('"chapters"')
    await wrapper.find('[data-proposal-note]').setValue('可行')
    await wrapper.find('[data-proposal-accept]').trigger('click')
    expect(wrapper.emitted('resolve')?.[0]?.[0]).toEqual({ accept: true, note: '可行' })

    await wrapper.find('[data-proposal-reject]').trigger('click')
    expect(wrapper.emitted('resolve')?.[1]?.[0]).toEqual({ accept: false, note: '可行' })
  })

  it('已提交卡只读展示回执：选项标签与补充文本', () => {
    const wrapper = mount(DecisionCard, {
      props: {
        request: optionRequest({
          status: 'ANSWERED',
          replyType: 'ANSWER',
          replyOptionId: 'window',
          replyText: '补充A\n对话补充：门先虚掩',
        }),
      },
    })
    expect(wrapper.find('[data-decision-receipt]').exists()).toBe(true)
    expect(wrapper.find('[role="radiogroup"]').exists()).toBe(false)
    const text = wrapper.text()
    expect(text).toContain('已提交：')
    expect(text).toContain('改细节：从窗翻入')
    expect(text).toContain('补充A')
  })

  it('已失效卡展示失效状态且不可操作', () => {
    const wrapper = mount(DecisionCard, {
      props: { request: optionRequest({ status: 'OBSOLETE' }) },
    })
    expect(wrapper.find('[data-decision-receipt]').text()).toContain('已失效')
    expect(wrapper.find('[role="radio"]').exists()).toBe(false)
  })

  it('已裁定提案展示回执与备注', () => {
    const wrapper = mount(DecisionCard, {
      props: {
        proposal: proposal({ status: 'ACCEPTED', resolutionNote: '按此派生', successorRunId: 32 }),
      },
    })
    const receipt = wrapper.find('[data-proposal-receipt]')
    expect(receipt.text()).toContain('已接受')
    expect(receipt.text()).toContain('按此派生')
  })

  it('提交中 aria-busy 且禁用操作', () => {
    const wrapper = mount(DecisionCard, { props: { request: optionRequest(), busy: true } })
    expect(wrapper.find('[data-pending-request]').attributes('aria-busy')).toBe('true')
    expect(wrapper.find('[data-option-id="window"]').attributes('disabled')).toBeDefined()
  })
})
