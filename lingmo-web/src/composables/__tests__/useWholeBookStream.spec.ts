import { effectScope } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { streamBookRun, type StreamBookRunOptions, type WholeBookStreamEvent } from '@/api/wholeBookStream'
import { setTokens, clearTokens } from '@/utils/token'
import { useWholeBookStream } from '../useWholeBookStream'

interface DeferredStream {
  emit(ev: WholeBookStreamEvent): void
  open(): void
  fail(err: Error): void
  end(): void
  signal?: AbortSignal
  runId: number
}

function createFakeStream() {
  const streams: DeferredStream[] = []
  const streamFn = vi.fn(
    (
      _bookId: number,
      runId: number,
      onEvent: (ev: WholeBookStreamEvent) => void,
      options?: StreamBookRunOptions,
    ) =>
      new Promise<void>((resolve, reject) => {
        const entry: DeferredStream = {
          runId,
          signal: options?.signal,
          open: () => options?.onOpen?.(),
          emit: (ev) => onEvent(ev),
          fail: (err) => reject(err),
          end: () => resolve(),
        }
        streams.push(entry)
      }),
  )
  return { streamFn, streams }
}

function sseResponse(chunks: string[], status = 200): Response {
  const encoder = new TextEncoder()
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) controller.enqueue(encoder.encode(chunk))
      controller.close()
    },
  })
  return new Response(stream, {
    status,
    headers: { 'Content-Type': 'text/event-stream' },
  })
}

async function flushMicrotasks() {
  await Promise.resolve()
  await Promise.resolve()
}

describe('streamBookRun · SSE 客户端（fetch + 401 单飞刷新）', () => {
  beforeEach(() => {
    localStorage.clear()
    setTokens({ access_token: 'tok-1', refresh_token: 'ref-1', userId: 1 })
  })

  afterEach(() => {
    clearTokens()
    localStorage.clear()
  })

  it('以 GET + Bearer 头发起 SSE 请求并解析全部 7 类事件', async () => {
    const fetchImpl = vi.fn().mockResolvedValue(
      sseResponse([
        'event: snapshot\ndata: {"runId":7,"chapters":[{"chapterKey":"k1","ordinal":1,"stage":"WRITING","status":"RUNNING","round":1,"text":"雨落","wordCount":2}],"ts":1}\n\n',
        'event: stage\ndata: {"runId":7,"chapterKey":"k1","ordinal":1,"stage":"CRITIC","status":"STARTED","round":1,"ts":2}\n\n',
        'event: delta\ndata: {"runId":7,"chapterKey":"k1","ordinal":1,"text":"长街","reset":false,"ts":3}\n\n',
        'event: conflict\ndata: {"runId":7,"chapterKey":"k1","ordinal":1,"summary":"时间线冲突","issueCount":1,"ts":4}\n\n',
        'event: todo\ndata: {"runId":7,"kind":"AUTHOR_REQUEST","id":"r1","summary":"请确认","ts":5}\n\n',
        'event: chapter_done\ndata: {"runId":7,"chapterKey":"k1","ordinal":1,"status":"READY","candidateId":11,"actualWords":2400,"ts":6}\n\n',
        'event: run_status\ndata: {"runId":7,"status":"WAITING_CONFIRMATION","waitingReason":"TRIAL","ts":7}\n\n',
      ]),
    )
    const events: WholeBookStreamEvent[] = []
    const onOpen = vi.fn()

    await streamBookRun(8, 7, (ev) => events.push(ev), { fetchImpl, onOpen })

    expect(onOpen).toHaveBeenCalledTimes(1)
    expect(fetchImpl).toHaveBeenCalledWith(
      '/api/books/8/creation/runs/7/stream',
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({
          Accept: 'text/event-stream',
          Authorization: 'Bearer tok-1',
        }),
      }),
    )
    expect(events.map((e) => e.type)).toEqual([
      'snapshot',
      'stage',
      'delta',
      'conflict',
      'todo',
      'chapter_done',
      'run_status',
    ])
    expect(events[0]).toMatchObject({
      type: 'snapshot',
      data: { runId: 7, chapters: [{ chapterKey: 'k1', ordinal: 1, text: '雨落', wordCount: 2 }] },
    })
    expect(events[2]).toMatchObject({
      type: 'delta',
      data: { chapterKey: 'k1', text: '长街', reset: false },
    })
  })

  it('HTTP 401 时复用 client.refreshOnce 单飞刷新后重连一次', async () => {
    const refreshOnce = vi.fn(async () => {
      setTokens({ access_token: 'tok-2', refresh_token: 'ref-2', userId: 1 })
      return true
    })
    const fetchImpl = vi
      .fn()
      .mockResolvedValueOnce(new Response('unauthorized', { status: 401 }))
      .mockResolvedValueOnce(
        sseResponse(['event: run_status\ndata: {"runId":7,"status":"RUNNING","waitingReason":null,"ts":9}\n\n']),
      )
    const events: WholeBookStreamEvent[] = []

    await streamBookRun(8, 7, (ev) => events.push(ev), { fetchImpl, client: { refreshOnce } })

    expect(refreshOnce).toHaveBeenCalledTimes(1)
    expect(refreshOnce).toHaveBeenCalledWith('tok-1')
    expect(fetchImpl).toHaveBeenCalledTimes(2)
    const secondHeaders = (fetchImpl.mock.calls[1][1] as RequestInit).headers as Record<string, string>
    expect(secondHeaders.Authorization).toBe('Bearer tok-2')
    expect(events).toHaveLength(1)
  })
})

describe('useWholeBookStream · 整书 SSE 状态机', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    Object.defineProperty(document, 'hidden', { value: false, configurable: true })
  })

  afterEach(() => {
    Object.defineProperty(document, 'hidden', { value: false, configurable: true })
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('snapshot 立即填充 liveDrafts（文本、阶段与字数）并在首帧到达后置为 connected', () => {
    const { streamFn, streams } = createFakeStream()
    const scope = effectScope()
    const state = scope.run(() => useWholeBookStream({ bookId: 8, streamFn }))!

    state.connect(7)
    streams[0].open()
    expect(state.connectionState.value).toBe('idle')

    streams[0].emit({
      type: 'snapshot',
      data: {
        runId: 7,
        ts: 1,
        chapters: [
          { chapterKey: 'k1', ordinal: 1, stage: 'WRITING', status: 'RUNNING', round: 1, text: '铜铃声响', wordCount: 4 },
        ],
      },
    })
    expect(state.connectionState.value).toBe('connected')

    expect(state.liveDrafts.value.k1).toEqual({
      chapterKey: 'k1',
      ordinal: 1,
      stage: 'WRITING',
      status: 'RUNNING',
      round: 1,
      text: '铜铃声响',
      words: 4,
    })
    scope.stop()
  })

  it('delta append 拼接正文；reset=true 整稿替换而非拼接', () => {
    const { streamFn, streams } = createFakeStream()
    const scope = effectScope()
    const state = scope.run(() => useWholeBookStream({ bookId: 8, streamFn }))!

    state.connect(7)
    streams[0].open()
    streams[0].emit({
      type: 'delta',
      data: { runId: 7, ts: 1, chapterKey: 'k1', ordinal: 1, text: '雾港', reset: false },
    })
    streams[0].emit({
      type: 'delta',
      data: { runId: 7, ts: 2, chapterKey: 'k1', ordinal: 1, text: '初冬', reset: false },
    })
    expect(state.liveDrafts.value.k1.text).toBe('雾港初冬')
    expect(state.liveDrafts.value.k1.words).toBe(4)

    streams[0].emit({
      type: 'delta',
      data: { runId: 7, ts: 3, chapterKey: 'k1', ordinal: 1, text: '重写后的开头', reset: true },
    })
    expect(state.liveDrafts.value.k1.text).toBe('重写后的开头')
    expect(state.liveDrafts.value.k1.words).toBe(6)
    scope.stop()
  })

  it('chapter_done 清除 liveDrafts[chapterKey] 并触发节流后的 onRefreshRun', async () => {
    const { streamFn, streams } = createFakeStream()
    const onRefreshRun = vi.fn()
    const scope = effectScope()
    const state = scope.run(() =>
      useWholeBookStream({ bookId: 8, streamFn, onRefreshRun, refreshThrottleMs: 300 }),
    )!

    state.connect(7)
    streams[0].open()
    streams[0].emit({
      type: 'snapshot',
      data: {
        runId: 7,
        ts: 1,
        chapters: [
          { chapterKey: 'k1', ordinal: 1, stage: 'POLISHING', status: 'RUNNING', round: 1, text: '正文一', wordCount: 3 },
          { chapterKey: 'k2', ordinal: 2, stage: 'WRITING', status: 'RUNNING', round: 1, text: '正文二', wordCount: 3 },
        ],
      },
    })

    streams[0].emit({
      type: 'chapter_done',
      data: { runId: 7, ts: 2, chapterKey: 'k1', ordinal: 1, status: 'READY', candidateId: 11, actualWords: 2400 },
    })
    streams[0].emit({
      type: 'chapter_done',
      data: { runId: 7, ts: 3, chapterKey: 'k2', ordinal: 2, status: 'READY', candidateId: 12, actualWords: 2500 },
    })

    expect(state.liveDrafts.value.k1).toBeUndefined()
    expect(state.liveDrafts.value.k2).toBeUndefined()
    expect(onRefreshRun).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(300)
    expect(onRefreshRun).toHaveBeenCalledTimes(2)
    scope.stop()
  })

  it('网络错误/非 200/意外中断按 1000→2000→5000→10000ms 退避重连，最终降级 fallback 且保留 liveDrafts', async () => {
    const { streamFn, streams } = createFakeStream()
    const scope = effectScope()
    const state = scope.run(() => useWholeBookStream({ bookId: 8, streamFn }))!

    state.connect(7)
    streams[0].open()
    streams[0].emit({
      type: 'snapshot',
      data: {
        runId: 7,
        ts: 1,
        chapters: [
          { chapterKey: 'k1', ordinal: 1, stage: 'WRITING', status: 'RUNNING', round: 1, text: '保留草稿', wordCount: 4 },
        ],
      },
    })
    expect(state.connectionState.value).toBe('connected')

    // 第 1 次断开 -> 等待 1000ms
    streams[0].fail(new Error('network error'))
    await flushMicrotasks()
    expect(state.connectionState.value).toBe('reconnecting')
    expect(state.liveDrafts.value.k1.text).toBe('保留草稿')
    await vi.advanceTimersByTimeAsync(999)
    expect(streamFn).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(1)
    expect(streamFn).toHaveBeenCalledTimes(2)

    // 第 2 次失败（HTTP 502）-> 等待 2000ms
    streams[1].fail(new Error('HTTP 502'))
    await flushMicrotasks()
    await vi.advanceTimersByTimeAsync(1999)
    expect(streamFn).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1)
    expect(streamFn).toHaveBeenCalledTimes(3)

    // 第 3 次失败（AbortError，非主动 disconnect）-> 等待 5000ms
    streams[2].fail(new DOMException('aborted', 'AbortError'))
    await flushMicrotasks()
    await vi.advanceTimersByTimeAsync(4999)
    expect(streamFn).toHaveBeenCalledTimes(3)
    await vi.advanceTimersByTimeAsync(1)
    expect(streamFn).toHaveBeenCalledTimes(4)

    // 第 4 次失败 -> 等待 10000ms
    streams[3].fail(new Error('timeout'))
    await flushMicrotasks()
    await vi.advanceTimersByTimeAsync(9999)
    expect(streamFn).toHaveBeenCalledTimes(4)
    await vi.advanceTimersByTimeAsync(1)
    expect(streamFn).toHaveBeenCalledTimes(5)

    // 第 5 次失败 -> 进入 fallback，不再紧密循环重连
    streams[4].fail(new Error('still down'))
    await flushMicrotasks()
    expect(state.connectionState.value).toBe('fallback')
    expect(state.liveDrafts.value.k1.text).toBe('保留草稿')
    // 轮询期间重复调用 connect(7) 不得打断 fallback 状态或重新启动循环
    state.connect(7)
    await vi.advanceTimersByTimeAsync(60_000)
    expect(streamFn).toHaveBeenCalledTimes(5)
    scope.stop()
  })

  it('HTTP 200 后零事件立即 EOF：不进入 connected、不复位退避，按 1s→2s→5s→10s 退避至 fallback', async () => {
    const { streamFn, streams } = createFakeStream()
    const scope = effectScope()
    const state = scope.run(() => useWholeBookStream({ bookId: 8, streamFn }))!

    state.connect(7)
    streams[0].open()
    streams[0].end()
    await flushMicrotasks()
    expect(state.connectionState.value).toBe('reconnecting')

    const delays = [1000, 2000, 5000, 10000]
    for (let i = 0; i < delays.length; i += 1) {
      await vi.advanceTimersByTimeAsync(delays[i] - 1)
      expect(streamFn).toHaveBeenCalledTimes(i + 1)
      await vi.advanceTimersByTimeAsync(1)
      expect(streamFn).toHaveBeenCalledTimes(i + 2)
      streams[i + 1].open()
      expect(state.connectionState.value).toBe('reconnecting')
      streams[i + 1].end()
      await flushMicrotasks()
    }

    expect(state.connectionState.value).toBe('fallback')
    await vi.advanceTimersByTimeAsync(60_000)
    expect(streamFn).toHaveBeenCalledTimes(5)
    scope.stop()
  })

  it('visibilitychange：hidden 断开，visible 重连', () => {
    const { streamFn, streams } = createFakeStream()
    const scope = effectScope()
    const state = scope.run(() => useWholeBookStream({ bookId: 8, streamFn }))!

    state.connect(7)
    streams[0].open()
    streams[0].emit({ type: 'snapshot', data: { runId: 7, ts: 1, chapters: [] } })
    expect(state.connectionState.value).toBe('connected')

    Object.defineProperty(document, 'hidden', { value: true, configurable: true })
    document.dispatchEvent(new Event('visibilitychange'))
    expect(streams[0].signal?.aborted).toBe(true)
    expect(state.connectionState.value).toBe('idle')

    Object.defineProperty(document, 'hidden', { value: false, configurable: true })
    document.dispatchEvent(new Event('visibilitychange'))
    expect(streamFn).toHaveBeenCalledTimes(2)
    expect(streams[1].runId).toBe(7)
    streams[1].open()
    streams[1].emit({ type: 'snapshot', data: { runId: 7, ts: 2, chapters: [] } })
    expect(state.connectionState.value).toBe('connected')
    scope.stop()
  })

  it('conflict 与 todo 回调触发，stage 连续性终态清理草稿', () => {
    const { streamFn, streams } = createFakeStream()
    const onConflict = vi.fn()
    const onTodo = vi.fn()
    const scope = effectScope()
    const state = scope.run(() =>
      useWholeBookStream({ bookId: 8, streamFn, onConflict, onTodo }),
    )!

    state.connect(7)
    streams[0].open()
    streams[0].emit({
      type: 'snapshot',
      data: {
        runId: 7,
        ts: 1,
        chapters: [
          { chapterKey: 'k1', ordinal: 1, stage: 'CONTINUITY', status: 'STARTED', round: 1, text: '正文', wordCount: 2 },
        ],
      },
    })
    streams[0].emit({
      type: 'conflict',
      data: { runId: 7, ts: 2, chapterKey: 'k1', ordinal: 1, summary: '时间线', issueCount: 1 },
    })
    streams[0].emit({
      type: 'todo',
      data: { runId: 7, ts: 3, kind: 'AUTHOR_REQUEST', id: 'r1', summary: '待答复' },
    })
    streams[0].emit({
      type: 'stage',
      data: { runId: 7, ts: 4, chapterKey: 'k1', ordinal: 1, stage: 'CONTINUITY', status: 'CONFLICT', round: 1 },
    })

    expect(onConflict).toHaveBeenCalledTimes(1)
    expect(onTodo).toHaveBeenCalledTimes(1)
    expect(state.liveDrafts.value.k1).toBeUndefined()
    scope.stop()
  })

  it('登录已过期或 401 鉴权失败直接降级 fallback，不空耗 4 次退避重试', async () => {
    const { streamFn, streams } = createFakeStream()
    const scope = effectScope()
    const state = scope.run(() => useWholeBookStream({ bookId: 8, streamFn }))!

    state.connect(7)
    streams[0].fail(new Error('登录已过期，请重新登录'))
    await flushMicrotasks()

    expect(state.connectionState.value).toBe('fallback')
    await vi.advanceTimersByTimeAsync(60_000)
    expect(streamFn).toHaveBeenCalledTimes(1)
    scope.stop()
  })
})
