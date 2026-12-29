/**
 * 整书创作 run 级实时 SSE 流客户端（GET /books/{bookId}/creation/runs/{runId}/stream）。
 * 复用 utils/sse.ts 的 fetch + Bearer + 401 单飞刷新与分帧解析，不使用原生 EventSource。
 * 事件载荷严格对齐后端 BookRunStreamEvent.java。
 */
import type { HttpClient } from '@/utils/http'
import { streamSse, type SseEvent } from '@/utils/sse'

export interface SnapshotChapterPayload {
  chapterKey: string
  ordinal: number
  stage?: string | null
  status?: string | null
  round?: number | null
  text: string
  wordCount: number
}

export interface BookRunSnapshotEvent {
  runId: number
  chapters: SnapshotChapterPayload[]
  ts: number
}

export interface BookRunStageEvent {
  runId: number
  chapterKey?: string | null
  ordinal: number
  stage: string
  status: string
  round: number
  ts: number
}

export interface BookRunDeltaEvent {
  runId: number
  chapterKey: string
  ordinal: number
  text: string
  reset: boolean
  ts: number
}

export interface BookRunConflictEvent {
  runId: number
  chapterKey: string
  ordinal: number
  summary: string
  issueCount: number
  ts: number
}

export interface BookRunTodoEvent {
  runId: number
  kind: string
  id: string
  summary: string
  ts: number
}

export interface BookRunChapterDoneEvent {
  runId: number
  chapterKey: string
  ordinal: number
  status: string
  candidateId?: number | null
  actualWords: number
  ts: number
}

export interface BookRunStatusEvent {
  runId: number
  status: string
  waitingReason?: string | null
  ts: number
}

export type WholeBookStreamEvent =
  | { type: 'snapshot'; data: BookRunSnapshotEvent }
  | { type: 'stage'; data: BookRunStageEvent }
  | { type: 'delta'; data: BookRunDeltaEvent }
  | { type: 'conflict'; data: BookRunConflictEvent }
  | { type: 'todo'; data: BookRunTodoEvent }
  | { type: 'chapter_done'; data: BookRunChapterDoneEvent }
  | { type: 'run_status'; data: BookRunStatusEvent }

export interface StreamBookRunOptions {
  signal?: AbortSignal
  /** 空闲熔断毫秒数（后端每 20s 发送 ping 心跳，默认 45s） */
  idleTimeoutMs?: number
  onOpen?: () => void
  /** 注入用于单测 */
  fetchImpl?: typeof fetch
  client?: Pick<HttpClient, 'refreshOnce'>
}

const KNOWN_RAW_EVENTS = new Set([
  'snapshot',
  'delta',
  'conflict',
  'todo',
  'chapter_done',
  'run_status',
])

function parseJsonObject(raw: string): Record<string, unknown> | null {
  try {
    const parsed = JSON.parse(raw) as unknown
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : null
  } catch {
    return null
  }
}

export function parseWholeBookSseEvent(sseEvent: SseEvent): WholeBookStreamEvent | null {
  if (sseEvent.type === 'stage') {
    const data = sseEvent.stage as unknown as Record<string, unknown>
    if (!data || typeof data !== 'object') return null
    return { type: 'stage', data: data as unknown as BookRunStageEvent }
  }
  if (sseEvent.type !== 'raw' || !KNOWN_RAW_EVENTS.has(sseEvent.event)) {
    return null
  }
  const data = parseJsonObject(sseEvent.data)
  if (!data) return null
  return { type: sseEvent.event, data } as unknown as WholeBookStreamEvent
}

export async function streamBookRun(
  bookId: number,
  runId: number,
  onEvent: (ev: WholeBookStreamEvent) => void,
  options: StreamBookRunOptions = {},
): Promise<void> {
  await streamSse(`/books/${bookId}/creation/runs/${runId}/stream`, {
    method: 'GET',
    signal: options.signal,
    idleTimeoutMs: options.idleTimeoutMs ?? 45_000,
    onOpen: options.onOpen,
    fetchImpl: options.fetchImpl,
    client: options.client,
    onEvent(sseEvent) {
      const parsed = parseWholeBookSseEvent(sseEvent)
      if (parsed) onEvent(parsed)
    },
  })
}
