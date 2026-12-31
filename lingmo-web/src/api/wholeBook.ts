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
import type { DecisionRequest } from '@/composables/dialogueTypes'
export type { AuthorOption } from '@/composables/dialogueTypes'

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
  /** 分卷章数（缺省不分卷）；每卷 1–30，合计等于 chapterCount */
  volumeChapterCounts?: number[] | null
}

/** 分卷概要（L1）：卷键稳定，区间为连续章序 */
export interface BookVolumeSummary {
  volumeKey?: string | null
  volumeNo?: number | null
  startOrdinal?: number | null
  endOrdinal?: number | null
  goal?: string | null
  mainConflict?: string | null
  turn?: string | null
  endChange?: string | null
  nextCondition?: string | null
  status?: string | null
}

/** 章节卡：列表顺序即阅读章序；chapterKey 由服务端分配，新增卡为 null（服务端派发），编辑时原样带回 */
export interface BookChapterCard {
  chapterKey?: string | null
  title: string
  objective: string
  plotTurn: string
  targetWords: number
  storyTime?: string | null
  /** L6 重点章提档：null 跟随任务档（标准），或 REFINED 精修 / PRECISE 精确 */
  qualityMode?: string | null
}

/** 规划正文：PUT 可编辑的部分（意图字段不在编辑范围内） */
export interface BookPlanContent {
  mainPlot?: string | null
  characterArcs?: string[] | null
  endingDirection?: string | null
  volumes?: BookVolumeSummary[] | null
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
  /** DEF-17：GENERATING 超过阈值（15 分钟）时后端标记卡死；generatingMs 为已用时（毫秒） */
  stalled?: boolean
  generatingMs?: number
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

/** 规划历史摘要（服务端恢复/版本切换） */
export interface BookPlanSummary {
  id: number
  revision: number
  status: BookPlanStatus
  sourcePlanId?: number | null
  version: number
  startOrdinal: number
  chapterCount: number
  endOrdinal: number
  createdAt?: string | null
}

export function listBookPlans(bookId: number, limit = 20): Promise<BookPlanSummary[]> {
  return http.get<BookPlanSummary[]>(`/books/${bookId}/creation/plans`, { params: { limit } })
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

/** 细化当前卷：派生 GENERATING 规划修订并登记卷细化任务（轮询到 DRAFT 后确认） */
export function refineBookVolume(bookId: number, planId: number, volumeKey: string): Promise<BookPlanVo> {
  return http.post<BookPlanVo>(`/books/${bookId}/creation/plans/${planId}/volumes/${volumeKey}/refine`)
}

/** 扩展规划：保留旧章卡，只生成新增章段（异步，返回 GENERATING 新规划） */
export function extendBookPlan(
  bookId: number,
  planId: number,
  payload: { expectedVersion: number; additionalChapters: number; targetChapterWords: number },
): Promise<BookPlanVo> {
  return http.post<BookPlanVo>(`/books/${bookId}/creation/plans/${planId}/extend`, payload)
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

/** 整书创作能力上限（默认段长/扩展上限/自主导演开关；后端配置化） */
export interface CreationCapabilities {
  maxChaptersPerRun: number
  maxPlanExtension: number
  autonomousEnabled?: boolean
}

export function getCreationCapabilities(bookId: number): Promise<CreationCapabilities> {
  return http.get<CreationCapabilities>(`/books/${bookId}/creation/capabilities`)
}

/* ================= P1：设定集（Story Bible） ================= */

export type BookBibleStatus = 'GENERATING' | 'DRAFT' | 'CONFIRMED' | 'FAILED'

export interface BibleRelationship {
  toKey: string
  type: string
  description?: string
  intensity?: number
}

export interface BibleCharacter {
  bibleKey?: string
  name: string
  role?: string
  gender?: string
  age?: number
  occupation?: string
  personality?: string
  appearance?: string
  background?: string
  abilities?: string
  weaknesses?: string
  goals?: string
  arc?: string
  relationships?: BibleRelationship[]
}

export interface BibleSetting {
  bibleKey?: string
  entityType: 'LOCATION' | 'FACTION' | 'ITEM' | 'WORLD_RULE' | string
  title: string
  canonical?: string
  aliases?: string[]
}

export interface BookBibleContent {
  synopsis?: string
  worldSetting?: string
  mainPlot?: string
  endingDirection?: string
  characterArcs?: string[]
  characters?: BibleCharacter[]
  settings?: BibleSetting[]
}

export interface BookBibleApplyReport {
  createdCharacters: number
  updatedCharacters: number
  skippedCharacters: number
  createdPages: number
  updatedPages: number
  skippedPages: number
  worldSettingApplied: boolean
  conflicts: string[]
}

export interface BookBibleVo {
  id: number
  bookId: number
  revision: number
  version: number
  status: BookBibleStatus
  source: string
  content: BookBibleContent | null
  failure?: string | null
  createdAt?: string | null
  updatedAt?: string | null
  appliedReport?: BookBibleApplyReport | null
}

/** AI 生成设定集草稿（异步，返回 GENERATING 新修订） */
export function generateBookBible(bookId: number, hint?: string): Promise<BookBibleVo> {
  return http.post<BookBibleVo>(`/books/${bookId}/creation/bible/generate`, hint ? { hint } : {})
}

export function getLatestBookBible(bookId: number): Promise<BookBibleVo | null> {
  return http.get<BookBibleVo | null>(`/books/${bookId}/creation/bible/latest`)
}

export function getBookBible(bookId: number, bibleId: number): Promise<BookBibleVo> {
  return http.get<BookBibleVo>(`/books/${bookId}/creation/bible/${bibleId}`)
}

/** 编辑草稿（乐观锁） */
export function editBookBible(
  bookId: number,
  bibleId: number,
  expectedVersion: number,
  content: BookBibleContent,
): Promise<BookBibleVo> {
  return http.put<BookBibleVo>(`/books/${bookId}/creation/bible/${bibleId}`, { expectedVersion, content })
}

/** 确认草稿（DRAFT → CONFIRMED） */
export function confirmBookBible(bookId: number, bibleId: number, expectedVersion: number): Promise<BookBibleVo> {
  return http.post<BookBibleVo>(`/books/${bookId}/creation/bible/${bibleId}/confirm`, { expectedVersion })
}

/** 应用：人物→角色卡、关系→关系边、设定→正典页、世界观→作品信息（幂等） */
export function applyBookBible(bookId: number, bibleId: number): Promise<BookBibleVo> {
  return http.post<BookBibleVo>(`/books/${bookId}/creation/bible/${bibleId}/apply`)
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

/** 任务冻结策略摘要（executionMode + 质量档，后端 Summary.policy） */
export interface BookRunPolicySummary {
  executionMode: string
  mode: string
}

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
  policy?: BookRunPolicySummary | null
  actions: string[]
  successorRunId?: number | null
}

/** 章节执行行（进度与采用范围判断） */
export interface BookRunChapter {
  chapterKey: string
  ordinal: number
  status: 'PENDING' | 'RUNNING' | 'CHECKING_CONTINUITY' | 'RETRY_WAIT' | 'READY' | 'ADOPTED' | 'NEEDS_ATTENTION' | 'CANCELLED'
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
  /** L6 提档质量档（章节卡）：null 为标准 */
  qualityMode?: string | null
  /** 本章当前阶段（WRITING / CRITIC / POLISHING 等） */
  currentStage?: string | null
  /** 本章当前尝试已结算 token（独立费用展示） */
  tokensUsed?: number
  /** 本章未通过且未裁定的连续性问题数（轻量汇总） */
  pendingContinuityCount?: number | null
  /** 本章高危审校问题数（轻量汇总） */
  highReviewIssueCount?: number | null
}

/** 待处理连续性问题摘要（轻量只读视图，不含正文） */
export interface PendingIssueSummary {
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

/** A4/A6 待处理作者请求（问询 / 重写授权） */
export interface AuthorRequest extends DecisionRequest {
  id: number
  runId: number
  decisionId?: number | null
  originRole: string
  executionTaskId?: number | null
  nodeId?: string | null
  attempt?: number | null
  snapshotId?: number | null
  suspendedStepNo?: number | null
  repliedAt?: string | null
  consumedAt?: string | null
  createdAt: string
}

/** A4/A6 待处理规划变更提案 */
export interface PlanProposal {
  id: number
  proposalId: string
  runId: number
  decisionId?: number | null
  basePlanId: number
  basePlanVersion: number
  diff: string
  reason: string
  impact?: string | null
  status: string
  version: number
  resolvedAt?: string | null
  resolutionNote?: string | null
  successorPlanId?: number | null
  successorRunId?: number | null
  createdAt: string
}

/** 对话时间线消息（作者与导演，送达后进入导演下一回合上下文） */
export interface DialogueMessage {
  id: number
  messageId: string
  runId: number
  sender: string
  content: string
  deliveredAt?: string | null
  createdAt: string
}

/**
 * 对话时间线条目（服务端按 run 聚合 MESSAGE / AUTHOR_REQUEST / PLAN_PROPOSAL）：
 * MESSAGE 使用 sender/content；AUTHOR_REQUEST 使用 request；PLAN_PROPOSAL 使用 proposal。
 */
export interface DialogueItem {
  kind: 'MESSAGE' | 'AUTHOR_REQUEST' | 'PLAN_PROPOSAL'
  id: string
  createdAt: string
  sender?: string | null
  content?: string | null
  request?: AuthorRequest | null
  proposal?: PlanProposal | null
}

/** 单次任务的对话时间线与当前待处理卡 */
export interface DialogueVo {
  items: DialogueItem[]
  pendingRequest: AuthorRequest | null
  pendingProposal: PlanProposal | null
}

export interface SendDialogueMessageRequest {
  content: string
  clientMessageId: string
}

/** 刷新后仍可见的待处理卡点 */
export interface RunPending {
  authorRequest?: AuthorRequest | null
  planProposal?: PlanProposal | null
}

/** 任务详情：摘要 + 全部章节 + 用量 + 待处理卡点 */
export interface BookRunDetail {
  run: BookRunSummary
  chapters: BookRunChapter[]
  totalTokens: number
  usage: { usedTokens: number; reservedTokens: number; uncertainTokens: number }
  pending?: RunPending | null
  /** 书级 RAG 警告（Embedding 鉴权失败等确定性故障；无警告为 null/缺省） */
  ragWarning?: { code: string; message: string; at?: string | null } | null
}

/** 任务活动：当前在做什么 + 进度 + 过程事件（阶段/工具/决策/正典/结算） */
export interface RunActivityCurrent {
  runStatus: string
  waitingReason?: string | null
  chapterOrdinal?: number | null
  chapterKey?: string | null
  stage?: string | null
  round?: number | null
  node?: string | null
  startedAt?: string | null
  activeModelCall?: { node?: string | null; reservedTokens?: number | null; startedAt?: string | null } | null
}

export type RunActivityEventKind = 'STAGE' | 'TOOL' | 'DECISION' | 'SETTLEMENT' | 'CANON'

export interface RunActivityEvent {
  id: string
  at?: string | null
  kind: RunActivityEventKind
  chapterOrdinal?: number | null
  chapterKey?: string | null
  label: string
  detail?: string | null
  data?: Record<string, unknown> | null
}

export interface RunActivity {
  current: RunActivityCurrent
  progress: { adopted: number; ready: number; running: number; pending: number; total: number }
  events: RunActivityEvent[]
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
      checks?: Array<{
        checkId?: string
        kind?: string
        description?: string
        verdict?: string
        reason?: string
        adjudicated?: boolean
        adjudicationReason?: string | null
      }>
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

/** 换版重写影响：会作废的后序章 + L3 依赖证据（无证据时 conservative=true） */
export interface BookRewriteImpact {
  expectedVersion: number
  candidateId: number
  fromOrdinal: number
  endOrdinal: number
  laterCandidates: number[]
  evidence?: Array<{ ordinal: number; reason: string }> | null
  conservative?: boolean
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

export type BookExecutionMode = 'WORKFLOW' | 'AUTONOMOUS'
export type CreationMode = 'FAST' | 'STANDARD' | 'REFINED' | 'PRECISE'

/** 创建任务请求（planId 必填；trialEnabled 默认开 → 先试写第一章） */
export interface CreateRunRequest {
  planId: number
  expectedPlanVersion?: number
  executionMode: BookExecutionMode
  mode?: CreationMode
  /** 可选范围：起点必须为正文前缀后的第一章（后端校验）；终点不填时按 12 章上限截断 */
  startOrdinal?: number | null
  endOrdinal?: number | null
  trialEnabled?: boolean
  idempotencyKey: string
  /** 模式切换：来源任务 + 期望版本（同书已采用前缀复用） */
  sourceRunId?: number | null
  expectedSourceVersion?: number | null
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

/** 任务活动：当前阶段/进度 + 过程事件（只读；不改变任务） */
export function getRunActivity(
  bookId: number,
  runId: number,
  params?: { limit?: number; chapterOrdinal?: number },
): Promise<RunActivity> {
  return http.get<RunActivity>(`/books/${bookId}/creation/runs/${runId}/activity`, { params })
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

/** 基于最新正文重建任务：重建续写基线与确认版规划，取消旧任务并从首个未写章新建任务（返回新任务摘要） */
export function rebuildBookRun(bookId: number, runId: number, expectedVersion: number): Promise<BookRunSummary> {
  return http.post<BookRunSummary>(`/books/${bookId}/creation/runs/${runId}/rebuild`, { expectedVersion })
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

/* ================= A2/A4/A6：导演决策、作者卡点与规划提案 ================= */

/** 导演决策（回合/动作/目标/理由/证据/状态/用量） */
export interface DirectorDecision {
  id: number
  round: number
  action: string
  targetChapterKey?: string | null
  targetRangeStart?: number | null
  targetRangeEnd?: number | null
  candidateRevision?: number | null
  reason: string
  evidenceIds: number[]
  status: string
  childTaskId?: number | null
  inputTokens?: number | null
  outputTokens?: number | null
  totalTokens?: number | null
  detail?: string | null
  createdAt: string
}

/** 执行章卡版本（导演细化产生） */
export interface ExecutionCard {
  revision: number
  card: string
}

export function listDirectorDecisions(bookId: number, runId: number, limit = 50): Promise<DirectorDecision[]> {
  return http.get<DirectorDecision[]>(`/books/${bookId}/creation/runs/${runId}/decisions`, { params: { limit } })
}

export function listAuthorRequests(bookId: number, runId: number, limit = 50): Promise<AuthorRequest[]> {
  return http.get<AuthorRequest[]>(`/books/${bookId}/creation/runs/${runId}/author-requests`, { params: { limit } })
}

/** 答复作者卡点：QUESTION 用 ANSWER（可带 optionId 与补充文本）；REWRITE_AUTHORIZATION 用 APPROVE/REJECT */
export function respondAuthorRequest(
  bookId: number,
  runId: number,
  requestId: string,
  payload: {
    expectedVersion: number
    replyType: 'ANSWER' | 'APPROVE' | 'REJECT'
    text?: string | null
    candidateId?: number | null
    optionId?: string | null
  },
): Promise<AuthorRequest> {
  return http.post<AuthorRequest>(
    `/books/${bookId}/creation/runs/${runId}/author-requests/${requestId}/respond`,
    payload,
  )
}

/** 获取对话时间线与当前待处理卡（不改变任务） */
export function getRunDialogue(
  bookId: number,
  runId: number,
  params?: { limit?: number },
): Promise<DialogueVo> {
  return http.get<DialogueVo>(`/books/${bookId}/creation/runs/${runId}/dialogue`, { params })
}

/** 向导演发送一条对话消息（仅存在待处理卡时可发；clientMessageId 幂等） */
export function postDialogueMessage(
  bookId: number,
  runId: number,
  payload: SendDialogueMessageRequest,
): Promise<DialogueMessage> {
  return http.post<DialogueMessage>(`/books/${bookId}/creation/runs/${runId}/dialogue/messages`, payload)
}

export function listPlanProposals(bookId: number, runId: number, limit = 50): Promise<PlanProposal[]> {
  return http.get<PlanProposal[]>(`/books/${bookId}/creation/runs/${runId}/proposals`, { params: { limit } })
}

/** 规划提案裁定：接受会派生确认版并创建后继任务 */
export function resolvePlanProposal(
  bookId: number,
  runId: number,
  proposalId: string,
  payload: { expectedVersion: number; accept: boolean; note?: string | null },
): Promise<PlanProposal> {
  return http.post<PlanProposal>(
    `/books/${bookId}/creation/runs/${runId}/proposals/${proposalId}/resolve`,
    payload,
  )
}

export function listExecutionCards(bookId: number, runId: number, chapterKey: string): Promise<ExecutionCard[]> {
  return http.get<ExecutionCard[]>(`/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/cards`)
}

/** 卷末审查问题（确定性预检与模型审查两路，服务端已校验引文） */
export interface BookReviewIssue {
  source: string
  kind: string
  severity: string
  chapterOrdinal: number
  relatedOrdinals?: number[] | null
  candidateId?: number | null
  candidateRevision?: number | null
  quote?: string | null
  quoteVerified: boolean
  description: string
}

/** 卷末审查报告（版本化；生成中 report 为 null） */
export interface BookVolumeReview {
  id: number
  bookId: number
  runId: number
  planId: number
  volumeKey?: string | null
  startOrdinal: number
  endOrdinal: number
  scopeComplete: boolean
  initiator: string
  status: string
  version: number
  failureCode?: string | null
  failureReason?: string | null
  report?: {
    summary?: string | null
    deterministicIssues: BookReviewIssue[]
    modelIssues: BookReviewIssue[]
    blockingCount: number
    warningCount: number
    infoCount: number
  } | null
  createdAt?: string | null
  updatedAt?: string | null
}

/** 手动发起卷末审查（缺省覆盖本次任务全范围） */
export function createBookReview(
  bookId: number,
  runId: number,
  payload: { volumeKey?: string | null; startOrdinal?: number | null; endOrdinal?: number | null } = {},
): Promise<BookVolumeReview> {
  return http.post<BookVolumeReview>(`/books/${bookId}/creation/runs/${runId}/review`, payload)
}

/** 语义误报裁定：绑定候选版本将某个非通过连续性判定标记为误报 */
export function resolveContinuityIssue(
  bookId: number,
  runId: number,
  chapterKey: string,
  issueId: string,
  payload: { expectedVersion: number; candidateId: number; candidateRevision: number; reason: string },
): Promise<unknown> {
  return http.post<unknown>(`/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/issues/${issueId}/resolve`, payload)
}

/** 查询指定任务下未通过且未裁定的连续性问题轻量摘要（不含正文） */
export function listRunIssues(bookId: number, runId: number): Promise<PendingIssueSummary[]> {
  return http.get<PendingIssueSummary[]>(`/books/${bookId}/creation/runs/${runId}/issues`)
}

/** 批量语义误报裁定：整批校验通过后统一写入，返回实际生效数量 */
export function resolveContinuityIssues(
  bookId: number,
  runId: number,
  payload: {
    expectedVersion: number
    items: Array<{
      chapterKey: string
      issueId: string
      candidateId: number
      candidateRevision: number
      reason: string
    }>
  },
): Promise<number> {
  return http.post<number>(`/books/${bookId}/creation/runs/${runId}/issues/resolve`, payload)
}

/** 查询最近一版卷末审查（无则 null） */
export function getBookReview(bookId: number, runId: number): Promise<BookVolumeReview | null> {
  return http.get<BookVolumeReview | null>(`/books/${bookId}/creation/runs/${runId}/review`)
}
