/**
 * 整书任务面板（Run* 子组件）共用的状态文案与纯展示辅助。
 * 只放常量与无状态函数，数据流仍由 WholeBookRunPanel 持有。
 */
import type { BookRunChapter, RunActivityEvent } from '@/api/wholeBook'

export const RUN_STATUS_LABEL: Record<string, string> = {
  QUEUED: '排队中',
  RUNNING: '生成中',
  WAITING_CONFIRMATION: '待确认',
  PAUSING: '暂停中',
  PAUSED: '已暂停',
  NEEDS_ATTENTION: '需处理',
  READY: '已完成',
  CANCELLED: '已取消',
}

/** 等待原因（A2/A4 新增 DECIDING 与作者卡点） */
export const RUN_WAITING_LABEL: Record<string, string> = {
  DECIDING: '导演决策中',
  WAITING_CHILD: '等待子任务',
  TRIAL: '待确认试写',
  AUTHOR_QUESTION: '等待作者答复',
  REWRITE_AUTHORIZATION: '等待重写授权',
  PLAN_CHANGE: '等待规划裁定',
  REVIEW_PENDING: '等待卷末审查',
  CONTINUITY: '等待连续性',
}

const STAGE_LABEL: Record<string, string> = {
  PLANNING: '规划',
  WRITING: '写作',
  CRITIC: '评审',
  POLISHING: '润色',
}

export function stageLabel(stage?: string | null): string {
  return stage ? STAGE_LABEL[stage] ?? stage : '准备中'
}

/** 可采用章：候选就绪且连续性通过；采用须从首个未采用章连续选择 */
export function adoptable(chapter: BookRunChapter): boolean {
  return chapter.status === 'READY' && chapter.continuityReady && !!chapter.candidateId
}

export function formatTime(at?: string | null): string {
  if (!at) return ''
  const date = new Date(at)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString('zh-CN', { hour12: false })
}

export function canonPages(event: RunActivityEvent): Array<{ id?: number; title?: string; version?: number }> {
  const pages = event.data?.pages
  return Array.isArray(pages) ? (pages as Array<{ id?: number; title?: string; version?: number }>) : []
}

export type PendingCheck = {
  chapterOrdinal: number
  chapterKey: string
  candidateId: number
  candidateRevision: number
  checkId: string
  kind?: string
  description?: string
  verdict?: string
  reason?: string | null
}

export interface BookAdoptionConflictItem {
  type: string
  ordinal?: number | null
  message: string
}
