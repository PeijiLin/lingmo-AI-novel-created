/**
 * AI 多智能体创作（规范 3.1 / 阶段 3 核心对接）
 *
 * 同步：SSE stage 进度时间线 + content 流式正文 → 朱批卡实时生长
 * 异步：提交 taskId → 轮询 creation_task 至终态（整章生成完成后由视图重载章节）
 */
import { computed, getCurrentScope, onScopeDispose, reactive, readonly } from 'vue'
import { runPipeline, submitAsyncPipeline, queryCreationTask, queryFinalDraft } from '@/api/pipeline'
import type { AiChatRequest, CreationMode } from '@/api/types'
import type { StageUsage } from '@/utils/sse'
import { reduceSseEvent, type StreamStage } from './sseReducer'
import { recoverTaskFromServer, usageFromTask, cancelTaskQuietly } from './taskRecovery'
import { createContentBatcher } from '@/utils/contentBatcher'
import { ENCODING_ERROR_MESSAGE, isMojibakeText } from '@/utils/textEncoding'

export type AiAction = '续写' | '润色' | '审校'
export type RunChannel = 'sync' | 'async'

/**
 * 单次 LLM 调用期间后端不发送任何字节，90 秒默认空闲熔断会把正常的长生成误判为超时。
 * 一次整章生成实测可达 2 分钟以上，这里留足 5 分钟。
 */
export const PIPELINE_IDLE_TIMEOUT_MS = 5 * 60_000

export type StageProgress = StreamStage

/** 朱批卡数据（稿纸边际旁注，规范签名元素） */
export interface VermilionNote {
  id: number
  kind: AiAction
  /** 锚定段落标题（章节题或「本章」） */
  label: string
  /** 流式累计正文 */
  text: string
  /** Tiptap 文档锚点（ProseMirror pos，由视图按策略计算） */
  anchorPos: number
  status: 'streaming' | 'ready' | 'adopted' | 'dismissed'
  /** POLISHING 草稿态：后续 REVISION 会整稿替换，此期间不可采纳/保存 */
  draft?: boolean
  /** DEF-07 持久化键：刷新后按 key 去重恢复 */
  key?: string
  /** DEF-07 归属：待采纳朱批按「书:章」落盘（localStorage，见 utils/pendingNotes） */
  bookId?: number
  chapterId?: number
}

export interface AiRunState {
  running: boolean
  action: AiAction | null
  mode: CreationMode
  channel: RunChannel
  stages: StageProgress[]
  currentStage: StageProgress | null
  streamText: string
  usage: StageUsage | null
  degraded: boolean
  error: string | null
  taskId: number | null
  taskStatus: string | null
  /** 手动中止：区别于失败 */
  aborted: boolean
  /** 六维墨评摘要 */
  review: import('@/api/types').ReviewDigest | null
  /** 本次运行是否发生断点续写（resume REVISION 置位） */
  resumePartial?: boolean
  /** 最近事件时刻（供等待时长显示） */
  lastEventAt?: number
  /** agent 事件轨迹（单章实时；InkTrace 数据源） */
  trace?: import('@/utils/trace').TraceEntry[]
}

let noteSeq = 0

/** DEF-07：朱批持久化稳定键（恢复时按 key 去重） */
function newNoteKey(): string {
  return typeof crypto !== 'undefined' && 'randomUUID' in crypto
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(36).slice(2)}`
}

export interface RunOptions {
  request: Omit<AiChatRequest, 'mode' | 'maxRewriteRounds'> & { mode?: CreationMode; maxRewriteRounds?: number }
  action: AiAction
  /** 朱批锚点（ProseMirror pos）与标签 */
  anchorPos: number
  label: string
  channel?: RunChannel
  /** 异步完成后回调（重载章节等） */
  onAsyncCompleted?: (task: { usage?: StageUsage; degraded?: boolean }) => void
}

export function useAiCreation() {
  const state = reactive<AiRunState>({
    running: false,
    action: null,
    mode: 'FAST',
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
    trace: [],
  })

  const notes = reactive<VermilionNote[]>([])

  let abortController: AbortController | null = null
  let pollTimer: ReturnType<typeof setTimeout> | null = null
  let resolvePoll: (() => void) | null = null
  /** 每次 run/abort 递增：迟到的在途响应属于旧 run，不得改写新 run 的状态。 */
  let runGeneration = 0

  function stopPolling() {
    if (pollTimer) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function finishPoll() {
    const resolve = resolvePoll
    resolvePoll = null
    resolve?.()
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      runGeneration += 1
      stopPolling()
      finishPoll()
      abortController?.abort()
      state.running = false
    })
  }

  const isRunning = computed(() => state.running)

  function resetRun(action: AiAction, mode: CreationMode, channel: RunChannel) {
    state.running = true
    state.action = action
    state.mode = mode
    state.channel = channel
    state.stages = []
    state.currentStage = null
    state.streamText = ''
    state.usage = null
    state.degraded = false
    state.error = null
    state.taskId = null
    state.taskStatus = null
    state.aborted = false
    state.review = null
    state.resumePartial = false
    state.lastEventAt = 0
    state.trace = []
  }

  function openNote(action: AiAction, label: string, anchorPos: number,
                   stamp?: { key?: string; bookId?: number; chapterId?: number }): number {
    const id = ++noteSeq
    notes.unshift({
      id,
      kind: action,
      label,
      text: '',
      anchorPos,
      status: 'streaming',
      key: stamp?.key,
      bookId: stamp?.bookId,
      chapterId: stamp?.chapterId,
    })
    return id
  }

  function patchNote(id: number, patch: Partial<VermilionNote>) {
    const note = notes.find((n) => n.id === id)
    if (note) Object.assign(note, patch)
  }

  function handleSseEvent(event: Parameters<typeof reduceSseEvent>[0], noteId: number) {
    reduceSseEvent(event, state, (patch) => patchNote(noteId, patch))
  }

  async function runSync(options: RunOptions, generation: number): Promise<void> {
    const { request, action, anchorPos, label } = options
    const mode = request.mode ?? 'FAST'
    resetRun(action, mode, 'sync')
    const noteId = openNote(action, label, anchorPos, {
      key: newNoteKey(),
      bookId: request.bookId,
      chapterId: request.chapterId,
    })
    abortController = new AbortController()
    const batcher = createContentBatcher((event) => handleSseEvent(event, noteId))

    try {
      await runPipeline(
        { ...request, mode },
        (event) => batcher.push(event),
        { signal: abortController.signal, idleTimeoutMs: PIPELINE_IDLE_TIMEOUT_MS },
      )
      batcher.flush()
      // 上游偶发以错误字符集返回正文：宁可报错也不让作者采纳一串替换符
      const finalText = notes.find((n) => n.id === noteId)?.text ?? state.streamText
      if (state.running && isMojibakeText(finalText)) {
        state.running = false
        state.error = ENCODING_ERROR_MESSAGE
        patchNote(noteId, { status: 'dismissed' })
        throw new Error(ENCODING_ERROR_MESSAGE)
      }
      // 流正常收尾但未见 COMPLETED（后端以流关闭代替事件）：置就绪
      if (state.running) {
        state.running = false
        if ((notes.find((n) => n.id === noteId)?.text ?? '').length > 0) {
          patchNote(noteId, { status: 'ready' })
        } else {
          patchNote(noteId, { status: 'dismissed' })
        }
      }
    } catch (err) {
      batcher.flush()
      // SSE 断线恢复（#8）：运行中已拿到 taskId 时，服务端仍在跑——轮询终态并取回终稿，
      // 不把网络断流当作任务失败（用户主动中止 / 新 run 接管时不做恢复）
      const recovered = await recoverAfterStreamError(noteId, generation)
      if (recovered) return
      state.running = false
      state.error = err instanceof Error ? err.message : String(err)
      const note = notes.find((n) => n.id === noteId)
      if (note && note.status === 'streaming') {
        // 失败但已有部分产出：保留为 ready 供作者取舍，否则收回
        patchNote(noteId, { status: note.text.length > 0 ? 'ready' : 'dismissed' })
      }
      throw err
    } finally {
      batcher.dispose()
      abortController = null
    }
  }

  /**
   * 同步 SSE 断线后的服务端恢复：凭 taskId 轮询至终态。
   * 返回 true 表示已接管收尾（状态/笔记已按恢复结果更新，不再抛出流错误）；
   * 返回 false 表示无法恢复（无 taskId / 被中止 / 超时），交回原失败处理。
   */
  async function recoverAfterStreamError(noteId: number, generation: number): Promise<boolean> {
    if (state.aborted || state.taskId == null || generation !== runGeneration) return false
    const taskId = state.taskId
    const recovered = await recoverTaskFromServer(taskId, {
      isCancelled: () => state.aborted || generation !== runGeneration,
    })
    if (state.aborted || generation !== runGeneration) return true // 已被中止/新 run 接管：不覆盖状态
    if (!recovered) return false
    if (recovered.status === 'COMPLETED') {
      if (recovered.text != null) {
        // 与正常收尾同口径：乱码终稿不得进入可采纳朱批
        if (isMojibakeText(recovered.text)) {
          state.error = ENCODING_ERROR_MESSAGE
          state.running = false
          patchNote(noteId, { status: 'dismissed', draft: false })
          return true
        }
        state.streamText = recovered.text
        patchNote(noteId, { text: recovered.text, draft: false })
      }
      state.usage = recovered.usage ?? null
      state.degraded = !!recovered.degraded
      state.error = null
      state.running = false
      patchNote(noteId, { status: state.streamText.length > 0 ? 'ready' : 'dismissed', draft: false })
      return true
    }
    state.running = false
    state.error = recovered.error ?? '任务失败'
    const note = notes.find((n) => n.id === noteId)
    if (note && note.status === 'streaming') {
      patchNote(noteId, { status: note.text.length > 0 ? 'ready' : 'dismissed' })
    }
    return true
  }

  /** 一直等到任务终态（或中止/超时）；只 await 一次轮询会让 run 在第一轮就提前 resolve。 */
  function pollTask(taskId: number, generation: number): Promise<void> {
    const deadline = Date.now() + 10 * 60 * 1000
    return new Promise<void>((resolve) => {
      resolvePoll = resolve
      const tick = async () => {
        if (generation !== runGeneration) return
        if (Date.now() > deadline) {
          state.error = '异步任务超时未完成（10 分钟）'
          state.running = false
          return finishPoll()
        }
        try {
          const task = await queryCreationTask(taskId)
          if (generation !== runGeneration) return
          state.taskStatus = task.status ?? null
          state.currentStage = task.currentStage
            ? { code: task.currentStage, status: 'RUNNING' }
            : state.currentStage
          if (task.status === 'COMPLETED') {
            state.degraded = !!task.degraded
            state.usage = usageFromTask(task)
            return finishPoll()
          }
          if (task.status === 'FAILED') {
            state.running = false
            state.error = task.error || '异步任务失败'
            return finishPoll()
          }
          if (task.status === 'CANCELLED') {
            // 协作式取消落终态（可能是服务端在阶段边界检测到取消请求后落账）
            state.aborted = true
            state.running = false
            state.error = task.error || '任务已取消'
            return finishPoll()
          }
        } catch (err) {
          // 轮询瞬时失败容忍，下轮重试
          console.warn('轮询任务进度失败，将重试', err)
        }
        if (generation !== runGeneration) return
        pollTimer = setTimeout(tick, 3000)
      }
      void tick()
    })
  }

  async function runAsync(options: RunOptions, generation: number): Promise<void> {
    const { request, action } = options
    const mode = request.mode ?? 'FAST'
    resetRun(action, mode, 'async')
    state.taskStatus = 'PENDING'
    try {
      const taskId = await submitAsyncPipeline({ ...request, mode })
      if (generation !== runGeneration) return
      state.taskId = taskId
      state.taskStatus = 'RUNNING'
      await pollTask(taskId, generation)
      if (generation !== runGeneration) return
      if (state.taskStatus === 'COMPLETED') {
        // 异步管道不写章节：把 artifact 里的终稿变成可采纳的朱批，不能只说“已落库”
        try {
          const draft = await queryFinalDraft(taskId)
          if (generation !== runGeneration) return
          if (isMojibakeText(draft?.text)) {
            state.error = ENCODING_ERROR_MESSAGE
          } else if (draft?.text) {
            notes.unshift({
              id: ++noteSeq,
              kind: action,
              label: `整章任务 #${taskId}`,
              text: draft.text,
              anchorPos: options.anchorPos ?? 0,
              status: 'ready',
              key: newNoteKey(),
              bookId: request.bookId,
              chapterId: request.chapterId,
            })
          }
        } catch (err) {
          if (generation !== runGeneration) return
          console.warn('终稿正文取回失败，任务仍为完成态', err)
        }
        // 终稿可取（或已确认取回失败）后才结束本次运行、通知调用方。
        state.running = false
        options.onAsyncCompleted?.({ usage: state.usage ?? undefined, degraded: state.degraded })
      }
    } catch (err) {
      if (generation !== runGeneration) return
      state.running = false
      state.error = err instanceof Error ? err.message : String(err)
      throw err
    }
  }

  function run(options: RunOptions): Promise<void> {
    if (state.running) return Promise.reject(new Error('创作流水线正在执行中'))
    const generation = ++runGeneration
    return (options.channel ?? 'sync') === 'async' ? runAsync(options, generation) : runSync(options, generation)
  }

  function abort() {
    const taskId = state.taskId
    runGeneration += 1
    abortController?.abort()
    stopPolling()
    finishPoll()
    state.running = false
    state.aborted = true
    state.error = '已手动中止'
    if (taskId != null) {
      // 协作式取消：通知服务端在下一阶段边界中止（省掉剩余模型调用）；失败静默不阻断本地中止
      cancelTaskQuietly(taskId)
    }
  }

  function dismissNote(id: number) {
    patchNote(id, { status: 'dismissed' })
  }

  function adoptNote(id: number) {
    patchNote(id, { status: 'adopted' })
  }

  function clearFinishedNotes() {
    for (let i = notes.length - 1; i >= 0; i -= 1) {
      if (notes[i].status === 'dismissed' || notes[i].status === 'adopted') notes.splice(i, 1)
    }
  }

  /**
   * DEF-07：恢复持久化的待采纳朱批（刷新/重进创作台后可继续采纳或放弃）。
   * 按 key 去重，重复恢复不会叠加；恢复的润色朱批因选区已失效，采纳时走既有「附于章末」降级。
   */
  function restoreNotes(records: Array<{
    key: string
    bookId: number
    chapterId: number
    kind: AiAction
    label: string
    text: string
    anchorPos: number
    draft?: boolean
  }>) {
    const existing = new Set(notes.map((n) => n.key).filter((k): k is string => !!k))
    for (const record of records) {
      if (!record.key || existing.has(record.key)) continue
      notes.unshift({
        id: ++noteSeq,
        kind: record.kind,
        label: record.label,
        text: record.text,
        anchorPos: record.anchorPos,
        status: 'ready',
        draft: record.draft ?? false,
        key: record.key,
        bookId: record.bookId,
        chapterId: record.chapterId,
      })
    }
  }

  return {
    state: readonly(state) as unknown as AiRunState,
    notes,
    isRunning,
    run,
    abort,
    dismissNote,
    adoptNote,
    clearFinishedNotes,
    restoreNotes,
  }
}
