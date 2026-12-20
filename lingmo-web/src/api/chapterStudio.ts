/**
 * 章节创作台（Chapter Studio）API。
 *
 * 路径说明：后端 context-path=/api，控制器映射
 * /books/{bookId}/creation/runs/{runId}/chapters/{chapterKey}/studio，
 * 真实路径为 /api/books/...（baseUrl '/api' + 下列 path）。
 */
import { http } from '@/utils/http'

export type StudioPrimaryAction = 'ADOPT' | 'PUBLISH' | 'RESOLVE_HIGH' | 'REVIEW_STALE' | 'WAIT'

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

export interface ChapterStudioVo {
  chapter: StudioChapter
  versions: StudioVersions
  workingCopy: StudioWorkingCopy
  review: StudioReview
  issues: StudioIssue[]
  capabilities: StudioCapabilities
}

export interface SaveWorkingCopyPayload {
  expectedRevision: number
  content: string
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
