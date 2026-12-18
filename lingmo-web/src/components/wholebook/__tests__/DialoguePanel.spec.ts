import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import DialoguePanel from '../DialoguePanel.vue'

const QUESTION = {
  id: 1,
  requestId: 'r1',
  runId: 31,
  originRole: 'DIRECTOR',
  requestType: 'QUESTION',
  question: '门锁怎么改？',
  status: 'PENDING',
  version: 2,
  allowOther: true,
  options: [
    { id: 'window', label: '从窗翻入', recommended: true },
    { id: 'unlock', label: '门未上锁' },
  ],
  createdAt: '2026-12-18T10:21:00Z',
}

const PENDING_ITEM = {
  kind: 'AUTHOR_REQUEST',
  id: 'req-1',
  createdAt: '2026-12-18T10:21:00Z',
  sender: null,
  content: null,
  request: QUESTION,
  proposal: null,
}

const MESSAGE_ITEM = {
  kind: 'MESSAGE',
  id: 'msg-1',
  createdAt: '2026-12-18T10:20:00Z',
  sender: 'AUTHOR',
  content: '先别让林照知道密道',
  request: null,
  proposal: null,
}

describe('DialoguePanel · 右栏对话页签', () => {
  it('有待处理卡时显示状态条、时间线与可用输入框', () => {
    const wrapper = mount(DialoguePanel, {
      props: {
        items: [MESSAGE_ITEM, PENDING_ITEM] as never,
        pendingRequest: QUESTION as never,
        pendingProposal: null,
      },
    })
    expect(wrapper.find('[data-dialogue-status="pending"]').text()).toContain('导演正在等你决定')
    const text = wrapper.text()
    expect(text).toContain('先别让林照知道密道')
    expect(text).toContain('门锁怎么改？')
    expect(wrapper.find('[data-dialogue-input]').attributes('disabled')).toBeUndefined()
  })

  it('无待处理卡时输入框禁用并显示引导空态', () => {
    const wrapper = mount(DialoguePanel, {
      props: { items: [], pendingRequest: null, pendingProposal: null },
    })
    expect(wrapper.find('[data-dialogue-status="idle"]').exists()).toBe(true)
    expect(wrapper.find('[data-dialogue-input]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-dialogue-empty]').exists()).toBe(true)
  })

  it('加载中且无条目时显示骨架而不是空态', () => {
    const wrapper = mount(DialoguePanel, {
      props: { items: [], pendingRequest: null, pendingProposal: null, loading: true },
    })
    expect(wrapper.find('[data-dialogue-skeleton]').exists()).toBe(true)
    expect(wrapper.find('[data-dialogue-empty]').exists()).toBe(false)
  })

  it('刷新失败展示内联错误条并保留上次数据，重试发出事件', async () => {
    const wrapper = mount(DialoguePanel, {
      props: {
        items: [MESSAGE_ITEM] as never,
        pendingRequest: null,
        pendingProposal: null,
        error: '网络中断',
      },
    })
    expect(wrapper.find('[data-ink-error]').text()).toContain('已保留上次数据')
    expect(wrapper.text()).toContain('先别让林照知道密道')
    await wrapper.find('[data-ink-error] button').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('决策卡提交转交 submit 处理器，输入框发送转交 send 处理器', async () => {
    const submit = vi.fn()
    const send = vi.fn().mockResolvedValue(true)
    const wrapper = mount(DialoguePanel, {
      props: {
        items: [PENDING_ITEM] as never,
        pendingRequest: QUESTION as never,
        pendingProposal: null,
        submit,
        send,
      },
    })
    await wrapper.find('[data-option-id="window"]').trigger('click')
    await wrapper.find('[data-decision-submit]').trigger('click')
    expect(submit).toHaveBeenCalledWith({ replyType: 'ANSWER', text: null, optionId: 'window' })

    await wrapper.find('[data-dialogue-input]').setValue('补充说明')
    await wrapper.find('[data-dialogue-input]').trigger('keydown', { key: 'Enter' })
    expect(send).toHaveBeenCalledWith('补充说明')
  })
})
