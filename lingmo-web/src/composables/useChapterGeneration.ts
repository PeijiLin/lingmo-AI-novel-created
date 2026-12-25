/**
 * 章节预览生成：SSE 归约（复用 useAiCreation 的归约函数）→ 拉大纲 → 生成可编辑草稿。
 * 预览不写业务表；采用时由调用方单次 addChapter 落库。
 */
import { getCurrentScope, onScopeDispose, reactive } from 'vue'
import { runPipeline, queryTaskOutline } from '@/api/pipeline'
import type { AiChatRequest, ChapterOutline } from '@/api/types'
import type { ChapterDraftInput } from '@/api/chapters'
import { countWords, textToTiptapDoc } from '@/utils/tiptap'
import { reduceSseEvent, type StreamRunState } from './sseReducer'
import { recoverTaskFromServer, cancelTaskQuietly } from './taskRecovery'
import { createContentBatcher } from '@/utils/contentBatcher'
import { PIPELINE_IDLE_TIMEOUT_MS } from './useAiCreation'
import { ENCODING_ERROR_MESSAGE, isMojibakeText } from '@/utils/textEncoding'
import { sanitizeDraftText } from '@/utils/draftText'

export interface ChapterGenerationState extends StreamRunState {
  outline: ChapterOutline | null
  /** Planner 降级/无产物：章名与简介走了前端兜底 */
  outlineFallback: boolean
}

export function useChapterGeneration() {
  const state = reactive<ChapterGenerationState>({
    running: false,
    stages: [],
    currentStage: null,
    streamText: '',
    usage: null,
    degraded: false,
    error: null,
    taskId: null,
    outline: null,
    outlineFallback: false,
    aborted: false,
    trace: [],
  })

  let abortController: AbortController | null = null

  // 卸载即止损：断流恢复轮询置 aborted 停止、本地 SSE 中止（与 useAiCreation 的 onScopeDispose 同语义；
  // 不通知服务端取消——离开页面不应误杀仍在正常收尾落 artifact 的服务端任务）
  if (getCurrentScope()) {
    onScopeDispose(() => {
      abortController?.abort()
      state.aborted = true
      state.running = false
    })
  }

  function reset() {
    state.running = true
    state.stages = []
    state.currentStage = null
    state.streamText = ''
    state.usage = null
    state.degraded = false
    state.error = null
    state.taskId = null
    state.outline = null
    state.outlineFallback = false
    state.aborted = false
    state.resumePartial = false
    state.lastEventAt = 0
    state.trace = []
  }

  /** abort 断流并协作式通知服务端取消（若已拿到运行中 taskId）：已产生的阶段产物保留 */
  function abort() {
    const taskId = state.taskId
    abortController?.abort()
    abortController = null
    state.running = false
    state.aborted = true
    state.error = '已停止接收结果，服务端可能仍在收尾；本次消耗不可退'
    if (taskId != null) {
      cancelTaskQuietly(taskId)
    }
  }

  function firstParagraph(text: string): string {
    return text.split(/\r?\n+/).map((p) => p.trim()).find((p) => p.length > 0) ?? ''
  }

  function buildDraft(): ChapterDraftInput {
    // P4：校验未通过的引用 id 在落稿时标 CiteMark invalid 失败态（不静默删除）
    const invalidCiteIds = new Set((state.trace ?? []).flatMap((entry) => entry.invalidCiteIds ?? []))
    return {
      title: (state.outline?.chapterTitle ?? '').trim().slice(0, 50),
      synopsis: (state.outline?.synopsis ?? '').trim().slice(0, 200),
      content: textToTiptapDoc(state.streamText, { invalidCiteIds }),
      wordCount: countWords(state.streamText.replace(/\[wiki:\d+\]/g, '')),
    }
  }

  async function generate(request: AiChatRequest, fallbackTitle: string): Promise<ChapterDraftInput> {
    reset()
    abortController = new AbortController()
    const batcher = createContentBatcher((event) => reduceSseEvent(event, state))
    try {
      try {
        await runPipeline(
          { ...request, preview: true, chapterId: undefined },
          (event) => batcher.push(event),
          { signal: abortController.signal, idleTimeoutMs: PIPELINE_IDLE_TIMEOUT_MS },
        )
      } catch (streamError) {
        batcher.flush()
        // SSE 断线恢复（#8）：运行中已拿到 taskId 时，服务端仍会跑完并落 artifact——
        // 凭 taskId 轮询终态并取回终稿，不把断流当失败
        const taskId = state.taskId
        const recovered = !state.aborted && taskId != null
          ? await recoverTaskFromServer(taskId, { isCancelled: () => !!state.aborted })
          : null
        if (recovered?.status === 'COMPLETED') {
          if (recovered.text != null) state.streamText = recovered.text
          state.usage = recovered.usage ?? null
          state.degraded = !!recovered.degraded
          state.error = null
        } else {
          if (recovered && !state.aborted) {
            state.error = recovered.error ?? '任务失败'
            state.running = false
          }
          throw streamError
        }
      }
      batcher.flush()
      if (state.running) state.running = false
      // 乱码正文不能进入草稿，否则「采用并创建」会把损坏内容写进章节。
      if (isMojibakeText(state.streamText)) {
        state.error = ENCODING_ERROR_MESSAGE
        throw new Error(ENCODING_ERROR_MESSAGE)
      }

      let outline: ChapterOutline | null = null
      if (state.taskId != null) {
        try {
          outline = await queryTaskOutline(state.taskId)
        } catch {
          outline = null
        }
      }
      if (!outline?.chapterTitle?.trim()) {
        // F8：Planner 降级或大纲产物缺失时，默认章名 + 正文首段兜底，不阻塞创建
        state.outlineFallback = true
        outline = {
          chapterTitle: fallbackTitle,
          synopsis: firstParagraph(sanitizeDraftText(state.streamText)).slice(0, 120),
        }
      }
      state.outline = outline
      return buildDraft()
    } catch (error) {
      batcher.flush()
      if (!state.error) state.error = error instanceof Error ? error.message : '生成失败'
      state.running = false
      throw error
    } finally {
      batcher.dispose()
      abortController = null
    }
  }

  return { state, generate, abort }
}
