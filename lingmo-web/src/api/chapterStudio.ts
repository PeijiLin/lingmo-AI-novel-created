/**
 * 章节创作台（Chapter Studio）API。
 *
 * 路径说明：后端 context-path=/api，控制器映射
 * /books/{bookId}/creation/runs/{runId}/chapters/{chapterKey}/studio，
 * 真实路径为 /api/books/...（baseUrl '/api' + 下列 path）。
 */
import { http } from '@/utils/http'

export type StudioPrimaryAction = 'ADOPT' | 'PUBLISH' | 'PUBLISHED' | 'RESOLVE_HIGH' | 'REVIEW_STALE' | 'WAIT'

export interface StudioChapter {
  ordinal: number
  chapterKey: string
  title?: string | null
  objective?: string | null
  plotTurn?: string | null
  status: string
  targetWords: number
  qualityMode?: string | null
  actualWords: number
}

export interface StudioVersions {
  candidateId?: number | null
  candidateRevision?: number | null
  finalDraftId?: number | null
  finalRevision?: number | null
  hasCandidate: boolean
}

export interface StudioWorkingCopy {
  revision: number
  content: string
  wordCount: number
  updatedAt?: string | null
  baseCandidateId?: number | null
  dirty: boolean
}

export interface StudioReviewDimension {
  code: string
  label: string
  score: number
  max: number
}

export interface StudioReview {
  status: 'NONE' | 'STALE' | 'READY'
  stale: boolean
  overallScore?: number | null
  approved?: boolean | null
  summary?: string | null
  dimensions: StudioReviewDimension[]
  issueCount: number
  highCount: number
  reviewedRevision?: number | null
}

export interface StudioIssueAnchor {
  paragraph: number
  start: number
  end: number
  verified: boolean
}

export interface StudioIssue {
  id: string
  source: 'CRITIC' | 'CONTINUITY'
  severity: 'HIGH' | 'MEDIUM' | 'LOW'
  type?: string | null
  evidence?: string | null
  problem?: string | null
  suggestion?: string | null
  anchor?: StudioIssueAnchor | null
  resolved: boolean
  resolution?: string | null
}

export interface StudioDecisionOption {
  plan: 'A' | 'B' | 'C'
  name: string
  sub: string
  description: string
  risk: 'low' | 'medium' | 'high' | string
  meta: string
}

export interface StudioDecision {
  issueId: string
  checkId: string
  kicker: string
  title: string
  description: string
  evidence?: string | null
  reason?: string | null
  resolved: boolean
  resolvedPlan?: 'A' | 'B' | 'C' | null
  resolvedNote?: string | null
  options: StudioDecisionOption[]
}

export interface StudioCanon {
  status: 'NOT_SYNCED' | 'SYNCING' | 'SYNCED' | 'FAILED'
  message: string
  settlementId?: number | null
  coreStatus?: string | null
  ragStatus?: string | null
  wikiStatus?: string | null
}

export interface StudioComparison {
  candidateText?: string | null
  finalText?: string | null
  hasFinal: boolean
}

export interface StudioAnnotation {
  id: number
  paragraph: number
  quote?: string | null
  note: string
  createdAt?: string | null
}

/** 引用来源（候选冻结快照里的证据）：正典页/知识库片段/前文正文，可追溯。 */
export interface StudioReference {
  kind: string
  id: number
  seq?: number | null
  pageId?: number | null
  anchorId?: number | null
  chapterOrdinal?: number | null
  sourceVersion?: string | null
  text?: string | null
}

export interface StudioBlocker {
  code: string
  message: string
  issueId?: string | null
}

export interface StudioCapabilities {
  canEdit: boolean
  canAdopt: boolean
  canPublish: boolean
  primaryAction: StudioPrimaryAction
  blockedReasons: StudioBlocker[]
}

export interface StudioPublished {
  published: boolean
  chapterId?: number | null
  contentRevision?: number | null
}

export interface ChapterStudioVo {
  chapter: StudioChapter
  versions: StudioVersions
  workingCopy: StudioWorkingCopy
  review: StudioReview
  issues: StudioIssue[]
  capabilities: StudioCapabilities
  decision?: StudioDecision | null
  canon?: StudioCanon | null
  comparison?: StudioComparison | null
  annotations?: StudioAnnotation[]
  published?: StudioPublished | null
}

export interface SaveWorkingCopyPayload {
  expectedRevision: number
  content: string
}

export interface DecideChapterPayload {
  expectedRevision: number
  issueId: string
  plan: 'A' | 'B' | 'C'
}

export interface ReReviewChapterPayload {
  expectedRevision: number
}

export interface AdoptChapterPayload {
  expectedVersion: number
}

export interface AnnotationPayload {
  paragraph: number
  quote?: string | null
  note: string
}

export function getChapterStudio(
  bookId: number,
  runId: number,
  chapterKey: string,
): Promise<ChapterStudioVo> {
  return http.get<ChapterStudioVo>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio`,
  )
}

export function getChapterReferences(
  bookId: number,
  runId: number,
  chapterKey: string,
): Promise<StudioReference[]> {
  return http.get<StudioReference[]>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/references`,
  )
}

export function saveChapterWorkingCopy(
  bookId: number,
  runId: number,
  chapterKey: string,
  payload: SaveWorkingCopyPayload,
): Promise<StudioWorkingCopy> {
  return http.put<StudioWorkingCopy>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/working-copy`,
    payload,
  )
}

export function decideChapter(
  bookId: number,
  runId: number,
  chapterKey: string,
  payload: DecideChapterPayload,
): Promise<ChapterStudioVo> {
  return http.post<ChapterStudioVo>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/decisions`,
    payload,
  )
}

export function reReviewChapter(
  bookId: number,
  runId: number,
  chapterKey: string,
  payload: ReReviewChapterPayload,
): Promise<ChapterStudioVo> {
  return http.post<ChapterStudioVo>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/re-review`,
    payload,
  )
}

export function adoptChapter(
  bookId: number,
  runId: number,
  chapterKey: string,
  payload: AdoptChapterPayload,
): Promise<ChapterStudioVo> {
  return http.post<ChapterStudioVo>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/adopt`,
    payload,
  )
}

export function addChapterAnnotation(
  bookId: number,
  runId: number,
  chapterKey: string,
  payload: AnnotationPayload,
): Promise<ChapterStudioVo> {
  return http.post<ChapterStudioVo>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/annotations`,
    payload,
  )
}

export function deleteChapterAnnotation(
  bookId: number,
  runId: number,
  chapterKey: string,
  annotationId: number,
): Promise<ChapterStudioVo> {
  return http.delete<ChapterStudioVo>(
    `/books/${bookId}/creation/runs/${runId}/chapters/${chapterKey}/studio/annotations/${annotationId}`,
  )
}
