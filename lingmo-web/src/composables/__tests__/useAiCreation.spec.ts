import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope } from 'vue'
import type { CreationTask } from '@/api/types'
import type { RunOptions } from '../useAiCreation'
import type { SseEvent } from '@/utils/sse'

/**
 * 事件脚本由 mock 的 runPipeline 依序回放，直接驱动 useAiCreation 的真实状态机。
 * 这里锁定的核心契约：REVISION 之后的 content 是整稿替换，不是追加。
 */
const script = vi.hoisted(() => ({
  events: [] as SseEvent[],
  options: undefined as { idleTimeoutMs?: number } | undefined,
  error: undefined as Error | undefined,
}))
const api = vi.hoisted(() => ({
  submitAsyncPipeline: vi.fn(),
  queryCreationTask: vi.fn(),
  queryFinalDraft: vi.fn(),
  cancelPipelineTask: vi.fn(),
}))

vi.mock('@/api/pipeline', () => ({
  runPipeline: async (
    _request: unknown,
    onEvent: (event: SseEvent) => void,
    options?: { idleTimeoutMs?: number },
  ) => {
    script.options = options
    for (const event of script.events) onEvent(event)
    if (script.error) throw script.error
  },
  ...api,
}))

import { useAiCreation } from '../useAiCreation'

function playback(events: SseEvent[]) {
  script.events = events
  const ai = useAiCreation()
  return {
    ai,
    run: () =>
      ai.run({
        request: { bookId: 1, userInput: '续写' },
        action: '续写',
        anchorPos: 0,
        label: '本章末尾',
      }),
  }
}

describe('useAiCreation · SSE 缓冲语义', () => {
  beforeEach(() => {
    script.events = []
    script.options = undefined
    script.error = undefined
  })

  it('流式请求携带足够长的空闲超时，正常长生成不会被 90 秒误杀', async () => {
    const { run } = playback([])

    await run()

    expect(script.options?.idleTimeoutMs).toBeGreaterThanOrEqual(300_000)
  })

  it('DEF-07：完成的朱批带 key/bookId/chapterId，可供按章持久化恢复', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2 } },
      { type: 'content', text: '生成的正文' },
      { type: 'stage', stage: { code: 'COMPLETED', status: 'COMPLETED', degraded: false } },
    ])
    ;(ai as unknown as { notes: Array<{ bookId?: number }> }).notes.length // 触发响应式可用性
    await ai.run({
      request: { bookId: 7, chapterId: 42, userInput: '续写' },
      action: '续写',
      anchorPos: 3,
      label: '本章末尾',
    })

    const note = ai.notes[0]
    expect(note.status).toBe('ready')
    expect(note.text).toBe('生成的正文')
    expect(note.key).toBeTruthy()
    expect(note.bookId).toBe(7)
    expect(note.chapterId).toBe(42)
  })

  it('DEF-07：restoreNotes 恢复 ready 朱批并按 key 去重', () => {
    const { ai } = playback([])
    const record = {
      key: 'persisted-key',
      bookId: 7,
      chapterId: 42,
      kind: '续写' as const,
      label: '本章末尾',
      text: '恢复的正文',
      anchorPos: 0,
    }
    ai.restoreNotes([record])
    ai.restoreNotes([record]) // 重复恢复不得叠加
    ai.restoreNotes([{ ...record, key: 'another', kind: '审校' }])

    expect(ai.notes).toHaveLength(2)
    expect(ai.notes[0].text).toBe('恢复的正文') // 后恢复的在最前
    expect(ai.notes[1].key).toBe('persisted-key')
    expect(ai.notes[1].status).toBe('ready')
  })

  it('REVIEW 事件填充六维墨评摘要，不改变正文缓冲', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2 } },
      { type: 'content', text: '正文' },
      {
        type: 'stage',
        stage: {
          code: 'CRITIC',
          status: 'REVIEW',
          review: {
            approved: false,
            overallScore: 6,
            readOnScore: 4,
            scores: { PLOT_ADVANCE: 4, ENDING_HOOK: 2 },
            lowDimensions: ['ENDING_HOOK'],
          },
        },
      },
    ])

    await run()

    expect(ai.state.review?.scores?.ENDING_HOOK).toBe(2)
    expect(ai.state.review?.lowDimensions).toEqual(['ENDING_HOOK'])
    expect(ai.state.streamText).toBe('正文')
  })

  it('resume REVISION 置位断点续写状态（徽标仅运行中展示，重置在下次运行）', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2 } },
      { type: 'content', text: '半截稿' },
      { type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 1, resume: true } },
      { type: 'content', text: '续写后续' },
      { type: 'stage', stage: { code: 'COMPLETED', status: 'COMPLETED', degraded: false } },
    ])

    await run()

    expect(ai.state.resumePartial).toBe(true)
    expect(ai.state.lastEventAt).toBeGreaterThan(0)
  })

  it('REVISION 清空缓冲，后续 content 为整稿替换而非追加', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2 } },
      { type: 'content', text: '旧稿开头' },
      { type: 'stage', stage: { code: 'CRITIC', status: 'STARTED', index: 2, total: 2 } },
      { type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 1 } },
      { type: 'content', text: '新稿全文' },
    ])

    await run()

    expect(ai.state.streamText).toBe('新稿全文')
    expect(ai.notes[0]?.text).toBe('新稿全文')
  })

  it('连续多次 REVISION 只保留最后一次 content', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2 } },
      { type: 'content', text: '第一版' },
      { type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 1 } },
      { type: 'content', text: '第二版' },
      { type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 2 } },
      { type: 'content', text: '第三版' },
    ])

    await run()

    expect(ai.notes[0]?.text).toBe('第三版')
  })

  it('POLISHING 草稿态保持到终稿替换，COMPLETED 后清除', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'POLISHING', status: 'STARTED', index: 4, total: 4, draft: true } },
      { type: 'content', text: '草稿正文' },
      { type: 'stage', stage: { code: 'POLISHING', status: 'REVISION', round: 1 } },
      { type: 'content', text: '终稿正文' },
      {
        type: 'stage',
        stage: {
          code: 'COMPLETED',
          status: 'COMPLETED',
          degraded: false,
          usage: { stages: 4, totalTokens: 100, elapsedMs: 200 },
        },
      },
    ])

    await run()

    expect(ai.notes[0]?.text).toBe('终稿正文')
    expect(ai.notes[0]?.draft).toBe(false)
    expect(ai.state.usage?.totalTokens).toBe(100)
  })

  it('异步整章任务完成后拉取终稿生成待采纳朱批', async () => {
    api.submitAsyncPipeline.mockResolvedValue(7)
    api.queryCreationTask.mockResolvedValue({ status: 'COMPLETED' })
    api.queryFinalDraft.mockResolvedValue({ text: '异步终稿', stage: 'WRITING' })

    const ai = useAiCreation()
    await ai.run({
      request: { bookId: 1, userInput: '续写' },
      action: '续写',
      anchorPos: 0,
      label: '本章末尾',
      channel: 'async',
    })

    expect(ai.notes[0]).toMatchObject({
      kind: '续写',
      text: '异步终稿',
      status: 'ready',
    })
  })

  it('SSE 断线后凭运行中 taskId 轮询恢复终稿，不把断流当失败', async () => {
    script.error = new Error('network broke')
    api.queryCreationTask.mockReset()
    api.queryFinalDraft.mockReset()
    api.queryCreationTask.mockResolvedValue({
      id: 66, status: 'COMPLETED', totalTokens: 120, elapsedMs: 900, degraded: false,
    })
    api.queryFinalDraft.mockResolvedValue({ text: '服务端终稿', stage: 'WRITING' })
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2, taskId: 66 } },
      { type: 'content', text: '半截正文' },
    ])

    await run()

    expect(ai.state.error).toBeNull()
    expect(ai.state.running).toBe(false)
    expect(ai.state.streamText).toBe('服务端终稿')
    expect(ai.state.usage).toEqual({ stages: 0, totalTokens: 120, elapsedMs: 900 })
    expect(ai.notes[0]).toMatchObject({ text: '服务端终稿', status: 'ready' })
    expect(api.queryCreationTask).toHaveBeenCalledWith(66)
  })

  it('SSE 断线恢复取回的终稿为乱码时拦截，不生成可采纳朱批', async () => {
    script.error = new Error('network broke')
    api.queryCreationTask.mockReset()
    api.queryFinalDraft.mockReset()
    api.queryCreationTask.mockResolvedValue({ id: 68, status: 'COMPLETED' })
    api.queryFinalDraft.mockResolvedValue({ text: '\uFFFD˼·\uFFFD'.repeat(12), stage: 'WRITING' })
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2, taskId: 68 } },
    ])

    await run()

    expect(ai.state.error).toContain('编码异常')
    expect(ai.state.running).toBe(false)
    expect(ai.notes[0]?.status).toBe('dismissed')
    expect(ai.state.streamText).toBe('')
  })

  it('SSE 断线恢复轮询到服务端失败时展示服务端错误', async () => {
    script.error = new Error('network broke')
    api.queryCreationTask.mockReset()
    api.queryCreationTask.mockResolvedValue({ id: 77, status: 'FAILED', error: '服务端渲染失败' })
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2, taskId: 77 } },
    ])

    await run()

    expect(ai.state.error).toBe('服务端渲染失败')
    expect(ai.state.running).toBe(false)
    expect(ai.notes[0]?.status).toBe('dismissed')
  })

  it('运行中 stage 事件携带 taskId，abort 时请求服务端协作取消', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2, taskId: 55 } },
      { type: 'content', text: '正文' },
    ])
    api.cancelPipelineTask.mockReset()
    api.cancelPipelineTask.mockResolvedValue(true)

    await run()
    expect(ai.state.taskId).toBe(55)
    ai.abort()

    expect(api.cancelPipelineTask).toHaveBeenCalledWith(55)
  })

  it('仅收到草稿事件时保持 draft=true（禁止采纳）', async () => {
    const { ai, run } = playback([
      { type: 'stage', stage: { code: 'POLISHING', status: 'STARTED', index: 4, total: 4, draft: true } },
      { type: 'content', text: '草稿正文' },
    ])

    await run()

    expect(ai.notes[0]?.draft).toBe(true)
  })
})

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: Error) => void
  const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no })
  return { promise, resolve, reject }
}

const asyncOptions: RunOptions = {
  request: { bookId: 1, userInput: '续写' },
  action: '续写',
  anchorPos: 12,
  label: '本章末尾',
  channel: 'async',
}

describe('useAiCreation · 异步运行生命周期', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.resetAllMocks()
    api.submitAsyncPipeline.mockResolvedValue(7)
    api.queryCreationTask.mockResolvedValue({ id: 7, status: 'RUNNING' })
    api.queryFinalDraft.mockResolvedValue({ text: '异步终稿', stage: 'WRITING' })
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('等待多轮至完成才返回，取回一次可采纳终稿并通知完成', async () => {
    api.queryCreationTask
      .mockResolvedValueOnce({ id: 7, status: 'PENDING' })
      .mockResolvedValueOnce({ id: 7, status: 'RUNNING', currentStage: 'WRITING' })
      .mockResolvedValueOnce({ id: 7, status: 'COMPLETED', totalTokens: 123, elapsedMs: 456, degraded: true })
    const ai = useAiCreation()
    const onAsyncCompleted = vi.fn(() => {
      expect(ai.notes[0]?.text).toBe('异步终稿')
    })
    let settled = false
    const run = ai.run({ ...asyncOptions, onAsyncCompleted }).then(() => { settled = true })

    await vi.advanceTimersByTimeAsync(0)
    expect(settled).toBe(false)
    expect(ai.state.running).toBe(true)
    expect(api.queryFinalDraft).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(3000)
    expect(ai.state.currentStage?.code).toBe('WRITING')
    expect(onAsyncCompleted).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(3000)
    await run

    expect(ai.notes).toHaveLength(1)
    expect(ai.notes[0]).toMatchObject({ text: '异步终稿', status: 'ready', anchorPos: 12 })
    expect(api.queryFinalDraft).toHaveBeenCalledExactlyOnceWith(7)
    expect(onAsyncCompleted).toHaveBeenCalledExactlyOnceWith({
      usage: { stages: 0, totalTokens: 123, elapsedMs: 456 }, degraded: true,
    })
    expect(ai.state.running).toBe(false)
    expect(ai.state.taskStatus).toBe('COMPLETED')
    expect(vi.getTimerCount()).toBe(0)
  })

  it('等待下一轮时中止会结束前端等待并清理定时器，保留后台 taskId', async () => {
    const ai = useAiCreation()
    const onAsyncCompleted = vi.fn()
    const run = ai.run({ ...asyncOptions, onAsyncCompleted })
    await vi.advanceTimersByTimeAsync(0)
    ai.abort()
    await run
    await vi.advanceTimersByTimeAsync(9000)

    expect(ai.state).toMatchObject({ running: false, aborted: true, taskId: 7, taskStatus: 'RUNNING' })
    expect(api.queryCreationTask).toHaveBeenCalledTimes(1)
    expect(api.queryFinalDraft).not.toHaveBeenCalled()
    expect(onAsyncCompleted).not.toHaveBeenCalled()
    expect(vi.getTimerCount()).toBe(0)
  })

  it('中止后的在途 RUNNING 响应不会重新创建轮询', async () => {
    const pending = deferred<CreationTask>()
    api.queryCreationTask.mockReturnValueOnce(pending.promise)
    const ai = useAiCreation()
    const run = ai.run(asyncOptions)
    await vi.advanceTimersByTimeAsync(0)
    ai.abort()
    pending.resolve({ id: 7, status: 'RUNNING', currentStage: 'OLD' })
    await run
    await vi.advanceTimersByTimeAsync(9000)

    expect(ai.state.currentStage).toBeNull()
    expect(api.queryCreationTask).toHaveBeenCalledTimes(1)
    expect(vi.getTimerCount()).toBe(0)
  })

  it.each(['COMPLETED', 'FAILED'] as const)('旧轮询 %s 响应不污染新 run 或调用旧回调', async (status) => {
    const pending = deferred<CreationTask>()
    api.queryCreationTask.mockReturnValueOnce(pending.promise)
    api.submitAsyncPipeline.mockResolvedValueOnce(7).mockResolvedValueOnce(8)
    const ai = useAiCreation()
    const onAsyncCompleted = vi.fn()
    const oldRun = ai.run({ ...asyncOptions, onAsyncCompleted })
    await vi.advanceTimersByTimeAsync(0)
    ai.abort()
    const newRun = ai.run(asyncOptions)
    await vi.advanceTimersByTimeAsync(0)
    pending.resolve({ id: 7, status, currentStage: 'OLD', error: '旧任务失败' })
    await oldRun
    await vi.advanceTimersByTimeAsync(0)

    expect(ai.state).toMatchObject({ taskId: 8, taskStatus: 'RUNNING', running: true, error: null })
    expect(ai.state.currentStage).toBeNull()
    expect(onAsyncCompleted).not.toHaveBeenCalled()
    expect(api.queryFinalDraft).not.toHaveBeenCalled()
    expect(ai.notes).toHaveLength(0)
    api.queryCreationTask.mockResolvedValueOnce({ id: 8, status: 'COMPLETED' })
    await vi.advanceTimersByTimeAsync(3000)
    await newRun
    expect(api.queryFinalDraft).toHaveBeenCalledExactlyOnceWith(8)
    expect(ai.notes[0]?.text).toBe('异步终稿')
    expect(vi.getTimerCount()).toBe(0)
  })

  it.each(['resolve', 'reject'] as const)('旧提交迟到 %s 不改写新 run', async (outcome) => {
    const pending = deferred<number>()
    api.submitAsyncPipeline.mockReturnValueOnce(pending.promise).mockResolvedValueOnce(8)
    const ai = useAiCreation()
    const oldRun = ai.run(asyncOptions).catch(() => {})
    ai.abort()
    const newRun = ai.run(asyncOptions)
    await vi.advanceTimersByTimeAsync(0)
    if (outcome === 'resolve') pending.resolve(7)
    else pending.reject(new Error('旧提交失败'))
    await oldRun
    await vi.advanceTimersByTimeAsync(0)

    expect(ai.state).toMatchObject({ taskId: 8, taskStatus: 'RUNNING', running: true, error: null })
    expect(api.queryCreationTask.mock.calls).toEqual([[8]])
    ai.abort()
    await newRun
    expect(vi.getTimerCount()).toBe(0)
  })

  it('终稿取回期间仍属于本次运行，中止后的旧终稿不能插入新 run', async () => {
    const pending = deferred<{ text: string }>()
    api.queryCreationTask.mockResolvedValueOnce({ id: 7, status: 'COMPLETED' })
    api.queryFinalDraft.mockReturnValueOnce(pending.promise)
    api.submitAsyncPipeline.mockResolvedValueOnce(7).mockResolvedValueOnce(8)
    const ai = useAiCreation()
    const onAsyncCompleted = vi.fn()
    const oldRun = ai.run({ ...asyncOptions, onAsyncCompleted })
    await vi.advanceTimersByTimeAsync(0)
    expect(ai.state.running).toBe(true)
    ai.abort()
    const newRun = ai.run(asyncOptions)
    await vi.advanceTimersByTimeAsync(0)
    pending.resolve({ text: '旧终稿' })
    await oldRun

    expect(ai.notes).toHaveLength(0)
    expect(ai.state).toMatchObject({ taskId: 8, running: true, taskStatus: 'RUNNING' })
    expect(onAsyncCompleted).not.toHaveBeenCalled()
    ai.abort()
    await newRun
  })

  it('轮询到 CANCELLED 终态时按取消收尾，不再拉取终稿', async () => {
    api.queryCreationTask.mockResolvedValue({ id: 7, status: 'CANCELLED', error: '用户已取消任务' })
    const ai = useAiCreation()
    const onAsyncCompleted = vi.fn()

    await ai.run({ ...asyncOptions, onAsyncCompleted })
    await vi.advanceTimersByTimeAsync(0)

    expect(ai.state).toMatchObject({ running: false, aborted: true, error: '用户已取消任务', taskStatus: 'CANCELLED' })
    expect(api.queryFinalDraft).not.toHaveBeenCalled()
    expect(onAsyncCompleted).not.toHaveBeenCalled()
    expect(vi.getTimerCount()).toBe(0)
  })

  it('所属作用域销毁时停止轮询，不继续更新已离开的视图', async () => {
    const scope = effectScope()
    const ai = scope.run(() => useAiCreation())!
    const run = ai.run(asyncOptions)
    await vi.advanceTimersByTimeAsync(0)
    scope.stop()
    expect(vi.getTimerCount()).toBe(0)
    expect(ai.state.running).toBe(false)
    await run
  })
})
