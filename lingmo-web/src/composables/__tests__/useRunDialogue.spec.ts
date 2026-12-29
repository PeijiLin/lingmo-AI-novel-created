import { effectScope, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  getRunDialogue: vi.fn(),
  postDialogueMessage: vi.fn(),
}))
vi.mock('@/api/wholeBook', () => api)

import { useRunDialogue } from '../useRunDialogue'

function dialogue(items: unknown[] = [], pendingRequest: unknown = null, pendingProposal: unknown = null) {
  return { items, pendingRequest, pendingProposal }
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

const PENDING_REQUEST = {
  id: 1,
  requestId: 'r1',
  runId: 31,
  originRole: 'DIRECTOR',
  requestType: 'QUESTION',
  question: '门锁怎么改？',
  status: 'PENDING',
  version: 2,
  createdAt: '2026-12-18T10:21:00Z',
}

describe('useRunDialogue · HITL 对话时间线', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    api.getRunDialogue.mockResolvedValue(dialogue([MESSAGE_ITEM]))
    api.postDialogueMessage.mockResolvedValue({
      id: 2,
      messageId: 'm2',
      runId: 31,
      sender: 'AUTHOR',
      content: '补充',
      createdAt: '2026-12-18T10:22:00Z',
    })
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('有 runId 时立即加载对话并暴露条目与待处理卡', async () => {
    api.getRunDialogue.mockResolvedValue(dialogue([MESSAGE_ITEM], PENDING_REQUEST))
    const scope = effectScope()
    const chat = scope.run(() => useRunDialogue(8, () => 31))!
    await vi.advanceTimersByTimeAsync(0)

    expect(api.getRunDialogue).toHaveBeenCalledWith(8, 31)
    expect(chat.items.value).toHaveLength(1)
    expect(chat.pendingRequest.value?.requestId).toBe('r1')
    expect(chat.canCompose.value).toBe(true)
    expect(chat.loaded.value).toBe(true)
    scope.stop()
  })

  it('无 runId 时不请求，runId 出现后加载', async () => {
    const runId = ref<number | null>(null)
    const scope = effectScope()
    const chat = scope.run(() => useRunDialogue(8, () => runId.value))!

    expect(api.getRunDialogue).not.toHaveBeenCalled()
    runId.value = 31
    await nextTick()
    await vi.advanceTimersByTimeAsync(0)

    expect(api.getRunDialogue).toHaveBeenCalledWith(8, 31)
    expect(chat.items.value).toHaveLength(1)
    scope.stop()
  })

  it('按 3 秒轮询刷新，shouldPoll 为 false 时停止', async () => {
    const active = ref(true)
    const scope = effectScope()
    scope.run(() => useRunDialogue(8, () => 31, { shouldPoll: () => active.value }))
    await vi.advanceTimersByTimeAsync(3000)
    expect(api.getRunDialogue).toHaveBeenCalledTimes(2)

    active.value = false
    await vi.advanceTimersByTimeAsync(9000)
    expect(api.getRunDialogue).toHaveBeenCalledTimes(2)
    scope.stop()
  })

  it('轮询失败保留上次数据并暴露错误，重试成功后清除错误', async () => {
    const scope = effectScope()
    const chat = scope.run(() => useRunDialogue(8, () => 31))!
    await vi.advanceTimersByTimeAsync(0)
    expect(chat.items.value).toHaveLength(1)

    api.getRunDialogue.mockRejectedValueOnce(new Error('网络中断'))
    await vi.advanceTimersByTimeAsync(3000)
    expect(chat.items.value).toHaveLength(1)
    expect(chat.error.value).toContain('已保留上次数据')

    api.getRunDialogue.mockResolvedValueOnce(dialogue([]))
    await chat.refresh()
    expect(chat.items.value).toHaveLength(0)
    expect(chat.error.value).toBeNull()
    scope.stop()
  })

  it('发送消息携带 clientMessageId，失败后相同内容重试复用同一幂等键', async () => {
    const scope = effectScope()
    const chat = scope.run(() => useRunDialogue(8, () => 31))!
    await vi.advanceTimersByTimeAsync(0)

    api.postDialogueMessage.mockRejectedValueOnce(new Error('发送失败'))
    await expect(chat.sendMessage('补充一句')).rejects.toThrow('发送失败')
    const firstPayload = api.postDialogueMessage.mock.calls[0][2]
    expect(firstPayload.content).toBe('补充一句')
    expect(typeof firstPayload.clientMessageId).toBe('string')

    await chat.sendMessage('补充一句')
    const retryPayload = api.postDialogueMessage.mock.calls[1][2]
    expect(retryPayload.clientMessageId).toBe(firstPayload.clientMessageId)
    expect(api.getRunDialogue.mock.calls.length).toBeGreaterThanOrEqual(2)

    await chat.sendMessage('另一句')
    const thirdPayload = api.postDialogueMessage.mock.calls[2][2]
    expect(thirdPayload.clientMessageId).not.toBe(firstPayload.clientMessageId)
    expect(chat.sending.value).toBe(false)
    scope.stop()
  })

  it('空白消息不发送', async () => {
    const scope = effectScope()
    const chat = scope.run(() => useRunDialogue(8, () => 31))!
    await vi.advanceTimersByTimeAsync(0)

    expect(await chat.sendMessage('   ')).toBe(false)
    expect(api.postDialogueMessage).not.toHaveBeenCalled()
    scope.stop()
  })

  it('refreshSignal 递增时立即触发对话刷新（配合 SSE todo 事件）', async () => {
    const refreshSignal = ref(0)
    const scope = effectScope()
    scope.run(() => useRunDialogue(8, () => 31, { shouldPoll: () => false, refreshSignal }))
    await vi.advanceTimersByTimeAsync(0)
    expect(api.getRunDialogue).toHaveBeenCalledTimes(1)

    refreshSignal.value += 1
    await nextTick()
    await vi.advanceTimersByTimeAsync(0)
    expect(api.getRunDialogue).toHaveBeenCalledTimes(2)
    scope.stop()
  })
})
