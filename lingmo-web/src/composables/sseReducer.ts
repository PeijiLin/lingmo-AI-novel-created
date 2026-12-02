/**
 * SSE 事件归约（useAiCreation 与章节预览共用）
 *
 * 锁定的语义：REVISION 之后的 content 是整稿替换而非追加；
 * COMPLETED/FAILED 终止运行；POLISHING 草稿态期间不可采纳。
 */
import type { SseEvent, StageUsage } from '@/utils/sse'
import type { ReviewDigest } from '@/api/types'
import { explainPipelineError } from '@/utils/aiError'
import { sanitizeDraftText } from '@/utils/draftText'

export interface StreamStage {
  code: string
  status: string
  index?: number
  total?: number
  round?: number
}

export interface StreamRunState {
  running: boolean
  stages: StreamStage[]
  currentStage: StreamStage | null
  streamText: string
  usage: StageUsage | null
  degraded: boolean
  error: string | null
  taskId?: number | null
  /** 手动中止（区别于失败：卷轴收虚线而非断笔） */
  aborted?: boolean
  /** 六维墨评摘要（CRITIC / REVIEW 事件携带） */
  review?: ReviewDigest | null
}

export interface StreamPatch {
  text?: string
  draft?: boolean
  status?: 'streaming' | 'ready' | 'adopted' | 'dismissed'
}

export function reduceSseEvent(
  event: SseEvent,
  state: StreamRunState,
  patch?: (patch: StreamPatch) => void,
): void {
  if (event.type === 'stage') {
    const s = event.stage
    if (s.status === 'STARTED') {
      const progress: StreamStage = { code: s.code, status: s.status, index: s.index, total: s.total }
      state.stages.push(progress)
      state.currentStage = progress
      patch?.({ draft: !!s.draft })
    } else if (s.status === 'REVISION') {
      // 后端语义：REVISION 之后的 content 是整稿替换，不是追加。
      state.streamText = ''
      patch?.({ text: '', draft: false })
      const progress: StreamStage = { code: s.code, status: s.status, round: s.round }
      state.stages.push(progress)
      state.currentStage = progress
    } else if (s.status === 'REVIEW' && s.review) {
      // 墨评只补充摘要，不推进阶段、不重置正文缓冲
      state.review = s.review
    } else if (s.code === 'COMPLETED') {
      state.degraded = !!s.degraded
      state.usage = s.usage ?? null
      state.taskId = s.taskId ?? state.taskId ?? null
      state.running = false
      patch?.({ status: 'ready', draft: false })
    } else if (s.code === 'FAILED') {
      state.error = explainPipelineError(s.error || '流水线执行失败')
      state.running = false
      patch?.({ status: 'dismissed', draft: false })
    }
    return
  }
  if (event.type === 'content') {
    // 每次对完整缓冲做一次清洗，跨 chunk 的半截标记不会泄漏
    state.streamText = sanitizeDraftText(state.streamText + event.text)
    patch?.({ text: state.streamText })
  }
}
