/**
 * SSE 事件归约（useAiCreation 与章节预览共用）
 *
 * 锁定的语义：REVISION 之后的 content 是整稿替换而非追加；
 * COMPLETED/FAILED 终止运行；POLISHING 草稿态期间不可采纳。
 */
import type { SseEvent, StageUsage } from '@/utils/sse'
import type { ReviewDigest } from '@/api/types'
import { explainPipelineError } from '@/utils/aiError'
import { reduceAgentEvent, type TraceEntry } from '@/utils/trace'

export interface StreamStage {
  code: string
  status: string
  index?: number
  total?: number
  round?: number
  /** 断点续写标记（REVISION 续写路径携带，供面板徽标区分回锋来源） */
  resume?: boolean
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
  /** 本次运行是否发生过断点续写（resume REVISION 置位，下次运行重置时清除） */
  resumePartial?: boolean
  /** 最近一次事件时刻（本地时钟，供面板显示阶段已等待时长） */
  lastEventAt?: number
  /** agent 事件轨迹（单章实时；按幂等键合并，跨轮保留） */
  trace?: TraceEntry[]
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
  state.lastEventAt = Date.now()
  if (event.type === 'agent') {
    if (!state.trace) state.trace = []
    reduceAgentEvent(state.trace, event.event)
    return
  }
  if (event.type === 'stage') {
    const s = event.stage
    // 后端在运行中即随 stage 事件下发 taskId（入口绑定），前端可在流未结束时发起取消/查询
    if (s.taskId != null) state.taskId = s.taskId
    if (s.status === 'STARTED') {
      const progress: StreamStage = { code: s.code, status: s.status, index: s.index, total: s.total }
      state.stages.push(progress)
      state.currentStage = progress
      patch?.({ draft: !!s.draft })
    } else if (s.status === 'REVISION') {
      // 后端语义：REVISION 之后的 content 是整稿替换，不是追加。
      state.streamText = ''
      patch?.({ text: '', draft: false })
      if (s.resume) state.resumePartial = true
      const progress: StreamStage = { code: s.code, status: s.status, round: s.round, resume: s.resume }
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
    // 状态存原文（Markdown 标记与内部注释都保留）：竣工落稿走 textToTiptapDoc 统一解析，
    // 提前剥除会让格式在落稿前永久丢失；渲染层预览再按纯文本口径清洗。
    state.streamText += event.text
    patch?.({ text: state.streamText })
  }
}
