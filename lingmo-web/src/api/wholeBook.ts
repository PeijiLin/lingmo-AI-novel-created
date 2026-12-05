/**
 * 整书创作（/books/{bookId}/creation/*，M2 规划接口 · M12 前端接入）
 *
 * 路径说明：后端 context-path=/api，控制器映射 /books/{bookId}/creation/plans，
 * 真实路径为 /api/books/{bookId}/creation/plans（baseUrl '/api' + 下列 path）。
 *
 * 规划生命周期：POST 生成（异步）→ GENERATING → DRAFT（可编辑，携带 expectedVersion）
 * → CONFIRMED（不可变确认版；可派生新规划）。FAILED 携带失败原因。
 * 受 novel.book-creation.enabled 开关控制，未开启时后端返回 40400。
 */
import { http, ApiClientError } from '@/utils/http'

/* ---------------- 类型（对齐后端 BookPlanRequest / BookPlanVo / BookPlanContent） ---------------- */

/** 创作意图：生成规划的一次性输入，确认后即锁定 */
export interface BookPlanIntent {
  synopsis: string
  targetTotalWords: number
  chapterCount: number
  targetChapterWords?: number | null
  pov?: string | null
  style?: string | null
  mainCharacters?: string[] | null
  lockedConstraints?: string[] | null
}

/** 章节卡：列表顺序即阅读章序；chapterKey 由服务端分配，新增卡为 null（服务端派发），编辑时原样带回 */
export interface BookChapterCard {
  chapterKey?: string | null
  title: string
  objective: string
  plotTurn: string
  targetWords: number
  storyTime?: string | null
}

/** 规划正文：PUT 可编辑的部分（意图字段不在编辑范围内） */
export interface BookPlanContent {
  mainPlot?: string | null
  characterArcs?: string[] | null
  endingDirection?: string | null
  chapters?: BookChapterCard[] | null
}

/** 续写基线：已采用正文前缀 + 已绑定空占位章（M3） */
export interface BookContinuationBaseline {
  startOrdinal: number
  prefix: Array<{ draftId: number; ordinal: number; contentRevision: number }>
  placeholders: Array<{ draftId: number; ordinal: number; contentRevision: number }>
}

export type BookPlanStatus = 'GENERATING' | 'DRAFT' | 'CONFIRMED' | 'FAILED'

export interface BookPlanVo {
  id: number
  bookId: number
  revision: number
  /** 并发版本：编辑/确认操作必须携带服务端当前版本 */
  version: number
  sourcePlanId?: number | null
  status: BookPlanStatus
  intent: BookPlanIntent
  content: BookPlanContent | null
  /** 确认前必须清空的校验提示（章数、章卡完整度、字数合计等） */
  validationIssues: string[]
  failure?: string | null
  continuation: BookContinuationBaseline
  /** 生成任务的失败分类与重试信息（GENERATING/FAILED 时展示） */
  failureCode?: string | null
  failureReason?: string | null
  retryAt?: string | null
}

/* ---------------- 接口 ---------------- */

/** 异步生成整书规划（可从已确认版派生：sourcePlanId 指向 CONFIRMED 规划） */
export function createBookPlan(
  bookId: number,
  payload: { intent: BookPlanIntent; sourcePlanId?: number | null },
): Promise<BookPlanVo> {
  return http.post<BookPlanVo>(`/books/${bookId}/creation/plans`, payload)
}

/** 查询规划：状态、章节卡、版本、校验提示与生成失败原因 */
export function getBookPlan(bookId: number, planId: number): Promise<BookPlanVo> {
  return http.get<BookPlanVo>(`/books/${bookId}/creation/plans/${planId}`)
}

/** 更新规划草稿（乐观锁：携带期望版本；版本不符返回冲突） */
export function editBookPlan(
  bookId: number,
  planId: number,
  expectedVersion: number,
  content: BookPlanContent,
): Promise<BookPlanVo> {
  return http.put<BookPlanVo>(`/books/${bookId}/creation/plans/${planId}`, { expectedVersion, content })
}

/** 确认规划为不可变版本（校验未通过时返回参数错误） */
export function confirmBookPlan(
  bookId: number,
  planId: number,
  expectedVersion: number,
): Promise<BookPlanVo> {
  return http.post<BookPlanVo>(`/books/${bookId}/creation/plans/${planId}/confirm`, { expectedVersion })
}

/** 整书功能未开启（后端开关关闭 → 40400）：面板据此收起入口 */
export function isWholeBookUnavailable(err: unknown): boolean {
  return err instanceof ApiClientError && err.code === 40400
}

/* ================= M13：整书任务（runs） ================= */

/** 任务状态机：QUEUED/RUNNING/WAITING_CONFIRMATION（试写确认）/PAUSING→PAUSED/NEEDS_ATTENTION/READY/CANCELLED */
export type BookRunStatus =
  | 'QUEUED'
  | 'RUNNING'
  | 'WAITING_CONFIRMATION'
  | 'PAUSING'
  | 'PAUSED'
  | 'NEEDS_ATTENTION'
  | 'READY'
  | 'CANCELLED'

/** 任务摘要（列表/操作返回） */
export interface BookRunSummary {
  id: number
  bookId: number
  planId: number
  planVersion: number
  sourceRunId?: number | null
  version: number
  startOrdinal: number
  endOrdinal: number
  status: BookRunStatus
  trialEnabled: boolean
  trialConfirmed: boolean
  waitingReason?: string | null
  detail?: string | null
  actions: string[]
  successorRunId?: number | null
}

/** 章节执行行（进度与采用范围判断） */
export interface BookRunChapter {
  chapterKey: string
  ordinal: number
  status: 'PENDING' | 'RUNNING' | 'READY' | 'ADOPTED' | 'NEEDS_ATTENTION' | 'CANCELLED'
  attempt: number
  executionTaskId?: number | null
  candidateId?: number | null
  continuityReady: boolean
  targetWords: number
  actualWords: number
  failureCode?: string | null
  failureReason?: string | null
  retryAt?: string | null
  adoptedDraftId?: number | null
  adoptedContentRevision?: number | null
}

/** 任务详情：摘要 + 全部章节 + 用量 */
export interface BookRunDetail {
  run: BookRunSummary
  chapters: BookRunChapter[]
  totalTokens: number
  usage: { usedTokens: number; reservedTokens: number; uncertainTokens: number }
}

/** 候选正文审阅（含流水线评审、连续性报告与占位章绑定信息） */
export interface BookRunCandidate {
  id: number
  revision: number
  text: string
  review?: unknown
  snapshotId: number
  fingerprint: string
  evidence?: unknown[]
  continuity?: {
    taskId?: number | null
    status?: string | null
    failureCode?: string | null
    failureReason?: string | null
    retryAt?: string | null
    report?: {
      storyTime?: string | null
      summary?: string | null
      warnings?: string[]
      checks?: Array<{ description?: string; verdict?: string }>
    } | null
  } | null
  sourceCandidateId?: number | null
  draftId?: number | null
  expectedContentRevision?: number | null
}

/** 历史候选版本（换版选择） */
export interface BookCandidateVersion {
  id: number
  revision: number
  sourceCandidateId?: number | null
}

/** 换版重写影响：会作废的后序章 */
export interface BookRewriteImpact {
  expectedVersion: number
  candidateId: number
  fromOrdinal: number
  endOrdinal: number
  laterCandidates: number[]
}

/** 批量采用结果（40900 冲突响应的 data 同构） */
export interface BookAdoptionVo {
  runVersion?: number | null
  chapters: Array<{
    chapterKey: string
    ordinal: number
    candidateId: number
    candidateRevision: number
    draftId: number
    contentRevision: number
  }>
  conflicts: Array<{
    type: string
    chapterKey?: string | null
    ordinal?: number | null
    message: string
  }>
}

/** 创建任务请求（planId 必填；trialEnabled 默认开 → 先试写第一章） */
export interface CreateRunRequest {
  planId: number
  expectedPlanVersion?: number
  executionMode: 'WORKFLOW'
  trialEnabled?: boolean
  idempotencyKey: string
}

/** 采用章节选择（draftId/expectedContentRevision 必须成对出现，来自候选绑定信息） */
export interface AdoptionSelection {
  chapterKey: string
  candidateId: number
  candidateRevision: number
  draftId?: number | null
  expectedContentRevision?: number | null
}

export type ChapterRetryMode = 'EXTRACTION' | 'STEP' | 'REWRITE'

/** 创建整书任务（默认整范围；trialEnabled 时先试写首章，完成后 WAITING_CONFIRMATION） */
export function createBookRun(bookId: number, request: CreateRunRequest): Promise<BookRunSummary> {
  return http.post<BookRunSummary>(`/books/${bookId}/creation/runs`, request)
}

/** 最近任务列表（恢复/挑后继） */
export function listBookRuns(bookId: number, limit = 10): Promise<BookRunSummary[]> {
  return http.get<BookRunSummary[]>(`/books/${bookId}/creation/runs`, { params: { limit } })
}

/** 任务详情（含章节进度与用量） */
export function getBookRun(bookId: number, runId: number): Promise<BookRunDetail> {
  return http.get<BookRunDetail>(`/books/${bookId}/creation/runs/${runId}`)
}

/** 暂停（子任务完成后再停） */
export function pauseBookRun(bookId: number, runId: number, expectedVersion: number): Promise<BookRunSummary> {
  return http.post<BookRunSummary>(`/books/${bookId}/creation/runs/${runId}/pause`, { expectedVersion })
}

/**
 * 继续 / 试写确认：
 * - WAITING_CONFIRMATION+TRIAL：不传 endOrdinal 按原范围继续；传 endOrdinal 缩减/扩展末章
 * - PAUSED / NEEDS_ATTENTION（可继续时）：不接受 endOrdinal
 */
export function resumeBookRun(
  bookId: number,
  runId: number,
  expectedVersion: number,
  endOrdinal?: number,
): Promise<BookRunSummary> {
  return http.post<BookRunSummary>(`/books/${bookId}/creation/runs/${runId}/resume`, {
    expectedVersion,
    endOrdinal: endOrdinal ?? null,
  })
}

/** 取消（不可恢复；READY 已完成任务不可取消） */
export function cancelBookRun(bookId: number, runId: number, expectedVersion: number): Promise<BookRunSummary> {
  return http.post<BookRunSummary>(`/books/${bookId}/creation/runs/${runId}/cancel`, { expectedVersion })
}

/**
 * 批量采用（连续 1–12 章）：
 * 成功返回采用明细；40900 冲突时 err.data 为同构 BookAdoptionVo（含 conflicts）。
 */
export function adoptBookRun(
  bookId: number,
  runId: number,
  expectedVersion: number,
  chapters: AdoptionSelection[],
): Promise<BookAdoptionVo> {
  return http.post<BookAdoptionVo>(`/books/${bookId}/creation/runs/${runId}/adopt`, {
    expectedVersion,
    chapters,
  })
}

/** 当前候选全文审阅（正文、评审、连续性、占位章绑定；无候选时返回 null） */
export function getRunChapterCandidate(
  bookId: number,
  runId: number,
  chapterKey: string,
): Promise<BookRunCandidate | null> {
  return http.get<BookRunCandidate | null>(`/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}`)
}

/** 历史候选版本列表（换版查看） */
export function listRunChapterCandidates(
  bookId: number,
  runId: number,
  chapterKey: string,
): Promise<BookCandidateVersion[]> {
  return http.get<BookCandidateVersion[]>(`/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/candidates`)
}

/** 换版重写影响（重写前确认将作废的后序章） */
export function getRewriteImpact(
  bookId: number,
  runId: number,
  chapterKey: string,
): Promise<BookRewriteImpact> {
  return http.get<BookRewriteImpact>(`/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/rewrite-impact`)
}

/** 章节重试：EXTRACTION（连续性提取）/ STEP（重跑）/ REWRITE（带反馈换版重写） */
export function retryRunChapter(
  bookId: number,
  runId: number,
  chapterKey: string,
  request: {
    expectedVersion: number
    candidateId?: number | null
    mode?: ChapterRetryMode
    reason?: string | null
    confirmImpact?: boolean
  },
): Promise<BookRunSummary> {
  return http.post<BookRunSummary>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/retry`,
    request,
  )
}

/** 采用冲突（40900）：返回携带 conflicts 的响应体，供面板列表展示 */
export function adoptionConflicts(err: unknown): BookAdoptionVo['conflicts'] | null {
  if (!(err instanceof ApiClientError) || err.code !== 40900) return null
  const data = err.data as BookAdoptionVo | undefined
  return data?.conflicts ?? null
}
