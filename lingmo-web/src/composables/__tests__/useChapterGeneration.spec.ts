import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { SseEvent } from '@/utils/sse'

interface RunOptions {
  signal: AbortSignal
  idleTimeoutMs?: number
}

const kit = vi.hoisted(() => ({
  events: [] as SseEvent[],
  outline: vi.fn(),
  queryCreationTask: vi.fn(),
  queryFinalDraft: vi.fn(),
  cancelPipelineTask: vi.fn(),
  runImpl: null as null | ((request: unknown, onEvent: (event: SseEvent) => void, options: RunOptions) => Promise<void>),
  requests: [] as Array<Record<string, unknown>>,
}))

vi.mock('@/api/pipeline', () => ({
  runPipeline: (request: unknown, onEvent: (event: SseEvent) => void, options: RunOptions) => {
    kit.requests.push(request as Record<string, unknown>)
    if (kit.runImpl) return kit.runImpl(request, onEvent, options)
    for (const event of kit.events) onEvent(event)
    return Promise.resolve()
  },
  queryTaskOutline: (taskId: number) => kit.outline(taskId),
  queryCreationTask: (taskId: number) => kit.queryCreationTask(taskId),
  queryFinalDraft: (taskId: number) => kit.queryFinalDraft(taskId),
  cancelPipelineTask: (taskId: number) => kit.cancelPipelineTask(taskId),
  submitAsyncPipeline: vi.fn(),
  queryRun: vi.fn(),
}))

import { useChapterGeneration } from '../useChapterGeneration'

describe('useChapterGeneration · 预览生成', () => {
  beforeEach(() => {
    kit.events = []
    kit.runImpl = null
    kit.requests = []
    kit.outline.mockReset()
    kit.queryCreationTask.mockReset()
    kit.queryFinalDraft.mockReset()
    kit.cancelPipelineTask.mockReset()
  })

  it('REVISION 清空缓冲，COMPLETED 拉大纲并填充三项', async () => {
    kit.events = [
      { type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 2, total: 4 } },
      { type: 'content', text: '旧稿开头' },
      { type: 'stage', stage: { code: 'WRITING', status: 'REVISION', round: 1 } },
      { type: 'content', text: '新稿全文' },
      { type: 'stage', stage: { code: 'COMPLETED', status: 'COMPLETED', taskId: 88, degraded: false } },
    ]
    kit.outline.mockResolvedValue({ chapterTitle: '雪夜', synopsis: '铸钟坊重开炉' })

    const gen = useChapterGeneration()
    const draft = await gen.generate({ bookId: 1, userInput: '', title: '长夜行' }, '第1章')

    expect(gen.state.streamText).toBe('新稿全文')
    expect(kit.outline).toHaveBeenCalledWith(88)
    expect(draft.title).toBe('雪夜')
    expect(draft.synopsis).toBe('铸钟坊重开炉')
    expect(draft.wordCount).toBeGreaterThan(0)
    expect(kit.requests[0]).toMatchObject({ bookId: 1, preview: true, title: '长夜行' })
    expect(kit.requests[0].chapterId).toBeUndefined()
  })

  it('预览链路携带与主链路一致的空闲超时（不被 90 秒默认误杀）', async () => {
    let seenIdle: number | undefined
    kit.runImpl = async (_request, _onEvent, options) => {
      seenIdle = options.idleTimeoutMs
    }
    kit.outline.mockRejectedValue(new Error('404'))

    const gen = useChapterGeneration()
    await gen.generate({ bookId: 1, userInput: '', title: '长夜行' }, '第1章')

    expect(seenIdle).toBeGreaterThanOrEqual(300_000)
  })

  it('大纲 404 时降级为默认章名 + 正文首段', async () => {
    kit.events = [
      { type: 'content', text: '第一段。\n第二段。' },
      { type: 'stage', stage: { code: 'COMPLETED', status: 'COMPLETED', taskId: 5 } },
    ]
    kit.outline.mockRejectedValue(new Error('404'))

    const gen = useChapterGeneration()
    const draft = await gen.generate({ bookId: 1, userInput: '' }, '第3章')

    expect(gen.state.outlineFallback).toBe(true)
    expect(draft.title).toBe('第3章')
    expect(draft.synopsis).toBe('第一段。')
  })

  it('FAILED 事件记录错误且不写业务草稿', async () => {
    kit.events = [{ type: 'stage', stage: { code: 'FAILED', status: 'FAILED', error: '模型超时' } }]

    const gen = useChapterGeneration()
    await gen.generate({ bookId: 1, userInput: '写' }, '第1章')

    // 超时类错误翻译为可执行提示（QA #06：等待建议 + 草稿保留说明）
    expect(gen.state.error).toContain('超时')
    expect(gen.state.error).toContain('稍后重试')
    expect(gen.state.running).toBe(false)
    expect(kit.outline).not.toHaveBeenCalled()
  })

  it('SSE 断线后凭运行中 taskId 轮询恢复终稿并生成草稿', async () => {
    kit.runImpl = async (_request, onEvent) => {
      onEvent({ type: 'stage', stage: { code: 'WRITING', status: 'STARTED', index: 1, total: 2, taskId: 91 } })
      onEvent({ type: 'content', text: '半截' })
      throw new Error('network broke')
    }
    kit.queryCreationTask.mockResolvedValueOnce({
      id: 91, status: 'COMPLETED', totalTokens: 88, elapsedMs: 500, degraded: false,
    })
    kit.queryFinalDraft.mockResolvedValueOnce({ text: '服务端恢复的正文', stage: 'WRITING' })
    kit.outline.mockResolvedValue({ chapterTitle: '雪夜', synopsis: '铸钟坊重开炉' })

    const gen = useChapterGeneration()
    const draft = await gen.generate({ bookId: 1, userInput: '' }, '第1章')

    expect(gen.state.error).toBeNull()
    expect(gen.state.streamText).toBe('服务端恢复的正文')
    expect(draft.title).toBe('雪夜')
    expect(draft.synopsis).toBe('铸钟坊重开炉')
    expect(draft.wordCount).toBeGreaterThan(0)
    expect(kit.queryCreationTask).toHaveBeenCalledWith(91)
  })

  it('abort 只断流，保留服务端 taskId 与不可退提示', async () => {
    kit.runImpl = (_request, _onEvent, options) => new Promise((_resolve, reject) => {
      options.signal.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')))
    })

    const gen = useChapterGeneration()
    const pending = gen.generate({ bookId: 1, userInput: '' }, '第1章')
    gen.abort()

    await expect(pending).rejects.toThrow()
    expect(gen.state.running).toBe(false)
    expect(gen.state.error).toContain('消耗不可退')
  })
})
