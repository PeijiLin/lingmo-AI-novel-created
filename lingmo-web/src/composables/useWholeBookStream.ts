/**
 * 整书创作 run 级 SSE 状态机：
 * - 维护 connectionState（idle / connected / reconnecting / fallback）与 liveDrafts（在途章节流式草稿）；
 * - 支持 snapshot 首帧覆盖、delta 增量/reset 整稿替换、chapter_done 清理与节流刷新；
 * - 异常中断/非 200 按 1000→2000→5000→10000ms 退避重连，耗尽后降级 fallback（保留已加载状态）；
 * - 标签页隐藏自动断开，恢复可见后自动重连。
 */
import { getCurrentScope, onScopeDispose, ref, type Ref } from 'vue'
import {
  streamBookRun,
  type BookRunChapterDoneEvent,
  type BookRunConflictEvent,
  type BookRunStageEvent,
  type BookRunStatusEvent,
  type BookRunTodoEvent,
  type WholeBookStreamEvent,
} from '@/api/wholeBookStream'

export type StreamConnectionState = 'idle' | 'connected' | 'reconnecting' | 'fallback'

export interface LiveChapterDraft {
  chapterKey: string
  ordinal: number
  stage?: string | null
  status?: string | null
  round?: number | null
  text: string
  words: number
}

export interface UseWholeBookStreamOptions {
  bookId: number
  /** chapter_done / run_status 触发的节流刷新回调 */
  onRefreshRun?: () => void
  onStage?: (ev: BookRunStageEvent) => void
  onConflict?: (ev: BookRunConflictEvent) => void
  onTodo?: (ev: BookRunTodoEvent) => void
  onChapterDone?: (ev: BookRunChapterDoneEvent) => void
  onRunStatus?: (ev: BookRunStatusEvent) => void
  /** 节流窗口（毫秒，默认 300ms） */
  refreshThrottleMs?: number
  /** 注入用于单测 */
  streamFn?: typeof streamBookRun
}

export interface UseWholeBookStreamReturn {
  connectionState: Ref<StreamConnectionState>
  liveDrafts: Ref<Record<string, LiveChapterDraft>>
  connect(runId: number): void
  disconnect(clearDrafts?: boolean): void
}

const RECONNECT_DELAYS_MS = [1000, 2000, 5000, 10000]
const WORD_RE = /[\u3400-\u4dbf\u4e00-\u9fff]|[a-zA-Z0-9]+/g
const TERMINAL_CONTINUITY_STATUSES = new Set(['COMPLETED', 'CONFLICT', 'FAILED'])

function countWords(text: string): number {
  const matches = text.match(WORD_RE)
  return matches ? matches.length : 0
}

function isAuthExpiryError(err: unknown): boolean {
  const status = (err as { status?: number } | null)?.status
  if (status === 401) return true
  const message = err instanceof Error ? err.message : String(err ?? '')
  return message.includes('登录已过期') || /\b401\b/.test(message)
}

export function useWholeBookStream(options: UseWholeBookStreamOptions): UseWholeBookStreamReturn {
  const streamFn = options.streamFn ?? streamBookRun
  const refreshThrottleMs = options.refreshThrottleMs ?? 300

  const connectionState = ref<StreamConnectionState>('idle')
  const liveDrafts = ref<Record<string, LiveChapterDraft>>({})

  let activeRunId: number | null = null
  let desiredRunId: number | null = null
  let controller: AbortController | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let refreshTimer: ReturnType<typeof setTimeout> | null = null
  let refreshPending = false
  let attempt = 0
  let generation = 0
  let disposed = false

  function clearReconnectTimer() {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }

  function clearRefreshTimer() {
    if (refreshTimer !== null) {
      clearTimeout(refreshTimer)
      refreshTimer = null
    }
    refreshPending = false
  }

  /** 首沿立即触发，窗口内后续事件合并为尾沿一次刷新 */
  function scheduleRefresh() {
    if (!options.onRefreshRun) return
    if (refreshTimer !== null) {
      refreshPending = true
      return
    }
    options.onRefreshRun()
    refreshTimer = setTimeout(() => {
      refreshTimer = null
      if (refreshPending) {
        refreshPending = false
        options.onRefreshRun?.()
      }
    }, refreshThrottleMs)
  }

  function removeDraft(chapterKey: string) {
    if (!(chapterKey in liveDrafts.value)) return
    const next = { ...liveDrafts.value }
    delete next[chapterKey]
    liveDrafts.value = next
  }

  function handleEvent(ev: WholeBookStreamEvent) {
    switch (ev.type) {
      case 'snapshot': {
        const next: Record<string, LiveChapterDraft> = {}
        for (const ch of ev.data.chapters ?? []) {
          const text = ch.text ?? ''
          next[ch.chapterKey] = {
            chapterKey: ch.chapterKey,
            ordinal: ch.ordinal,
            stage: ch.stage ?? null,
            status: ch.status ?? null,
            round: ch.round ?? null,
            text,
            words: ch.wordCount ?? countWords(text),
          }
        }
        liveDrafts.value = next
        return
      }
      case 'stage': {
        const { chapterKey, ordinal, stage, status, round } = ev.data
        if (chapterKey) {
          if (stage === 'CONTINUITY' && TERMINAL_CONTINUITY_STATUSES.has(status)) {
            removeDraft(chapterKey)
          } else {
            const prev = liveDrafts.value[chapterKey]
            liveDrafts.value = {
              ...liveDrafts.value,
              [chapterKey]: {
                chapterKey,
                ordinal: ordinal || prev?.ordinal || 0,
                stage,
                status,
                round,
                text: prev?.text ?? '',
                words: prev?.words ?? 0,
              },
            }
          }
        }
        options.onStage?.(ev.data)
        return
      }
      case 'delta': {
        const { chapterKey, ordinal, text, reset } = ev.data
        const prev = liveDrafts.value[chapterKey]
        const nextText = reset ? (text ?? '') : (prev?.text ?? '') + (text ?? '')
        liveDrafts.value = {
          ...liveDrafts.value,
          [chapterKey]: {
            chapterKey,
            ordinal: ordinal || prev?.ordinal || 0,
            stage: prev?.stage ?? null,
            status: prev?.status ?? null,
            round: prev?.round ?? null,
            text: nextText,
            words: countWords(nextText),
          },
        }
        return
      }
      case 'conflict':
        options.onConflict?.(ev.data)
        return
      case 'todo':
        options.onTodo?.(ev.data)
        return
      case 'chapter_done':
        removeDraft(ev.data.chapterKey)
        options.onChapterDone?.(ev.data)
        scheduleRefresh()
        return
      case 'run_status':
        options.onRunStatus?.(ev.data)
        scheduleRefresh()
        return
    }
  }

  function scheduleReconnect(runId: number, gen: number) {
    if (disposed || gen !== generation || desiredRunId !== runId) return
    if (typeof document !== 'undefined' && document.hidden) return
    if (attempt >= RECONNECT_DELAYS_MS.length) {
      connectionState.value = 'fallback'
      activeRunId = null
      return
    }
    const delay = RECONNECT_DELAYS_MS[attempt]
    attempt += 1
    connectionState.value = 'reconnecting'
    clearReconnectTimer()
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      if (disposed || gen !== generation || desiredRunId !== runId) return
      openConnection(runId)
    }, delay)
  }

  function openConnection(runId: number) {
    clearReconnectTimer()
    controller?.abort()
    const currentController = new AbortController()
    controller = currentController
    activeRunId = runId
    const gen = ++generation

    void streamFn(
      options.bookId,
      runId,
      (ev) => {
        if (disposed || gen !== generation || currentController.signal.aborted) return
        // 仅在收到首个有效 SSE 事件（如后端 subscribe() 首帧 snapshot）后才确认连接可用并复位退避；
        // 避免 HTTP 200 后立即空流 EOF 时无限 1s 重连并反复翻转 connectionState 饿死 3s 兜底轮询。
        if (attempt !== 0 || connectionState.value !== 'connected') {
          attempt = 0
          connectionState.value = 'connected'
        }
        handleEvent(ev)
      },
      {
        signal: currentController.signal,
      },
    )
      .then(() => {
        if (disposed || gen !== generation || currentController.signal.aborted) return
        scheduleReconnect(runId, gen)
      })
      .catch((err) => {
        if (disposed || gen !== generation || currentController.signal.aborted) return
        if (isAuthExpiryError(err)) {
          clearReconnectTimer()
          connectionState.value = 'fallback'
          activeRunId = null
          return
        }
        scheduleReconnect(runId, gen)
      })
  }

  function pauseConnection() {
    generation += 1
    clearReconnectTimer()
    controller?.abort()
    controller = null
    activeRunId = null
    connectionState.value = 'idle'
  }

  function connect(runId: number) {
    if (disposed) return
    const isSameRun = desiredRunId === runId
    if (desiredRunId != null && !isSameRun) {
      liveDrafts.value = {}
    }
    desiredRunId = runId
    if (typeof document !== 'undefined' && document.hidden) {
      pauseConnection()
      return
    }
    if (
      isSameRun &&
      (connectionState.value === 'fallback' ||
        reconnectTimer !== null ||
        (activeRunId === runId && controller && !controller.signal.aborted))
    ) {
      return
    }
    attempt = 0
    openConnection(runId)
  }

  function disconnect(clearDrafts = false) {
    desiredRunId = null
    pauseConnection()
    clearRefreshTimer()
    if (clearDrafts) liveDrafts.value = {}
  }

  function onVisibilityChange() {
    if (disposed || desiredRunId == null) return
    if (document.hidden) {
      pauseConnection()
    } else {
      attempt = 0
      openConnection(desiredRunId)
    }
  }

  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', onVisibilityChange)
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      disposed = true
      disconnect(false)
      if (typeof document !== 'undefined') {
        document.removeEventListener('visibilitychange', onVisibilityChange)
      }
    })
  }

  return {
    connectionState,
    liveDrafts,
    connect,
    disconnect,
  }
}
