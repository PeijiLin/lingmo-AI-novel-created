/**
 * Wiki 正典页 / 依据 / 图谱（后端 context-path /api + 控制器 /wiki → /api/wiki/*）
 */
import { http } from '@/utils/http'
import type {
  AliasReplaceResult,
  WikiAnchor,
  WikiBootstrapResult,
  WikiGraphData,
  WikiPage,
  WikiPageDetail,
} from './types'

export function listWikiPages(
  bookId: number,
  params?: { entityType?: string; status?: string },
): Promise<WikiPage[]> {
  return http.get<WikiPage[]>(`/wiki/${bookId}/pages`, { params })
}

export function getWikiPage(pageId: number): Promise<WikiPageDetail> {
  return http.get<WikiPageDetail>(`/wiki/page/${pageId}`)
}

export function createWikiPage(
  bookId: number,
  payload: {
    entityType: string
    entityKey?: string
    title: string
    canonical?: string
    attrs?: Record<string, unknown>
    aliases?: string[]
  },
): Promise<WikiPage> {
  return http.post<WikiPage>(`/wiki/${bookId}/page`, payload)
}

export function updateWikiPage(
  pageId: number,
  payload: { title?: string; canonical?: string; attrs?: Record<string, unknown> },
): Promise<WikiPage> {
  return http.put<WikiPage>(`/wiki/page/${pageId}`, payload)
}

export function replaceWikiAliases(pageId: number, aliases: string[]): Promise<AliasReplaceResult> {
  return http.put<AliasReplaceResult>(`/wiki/page/${pageId}/aliases`, { aliases })
}

export function changeWikiPageStatus(pageId: number, status: string): Promise<WikiPage> {
  return http.put<WikiPage>(`/wiki/page/${pageId}/status`, { status })
}

export function deleteWikiPage(pageId: number): Promise<void> {
  return http.delete<void>(`/wiki/page/${pageId}`)
}

export function listWikiAnchors(pageId: number): Promise<WikiAnchor[]> {
  return http.get<WikiAnchor[]>(`/wiki/page/${pageId}/anchors`)
}

export function getWikiGraph(
  bookId: number,
  params?: { chapter?: number; includeDraft?: boolean },
): Promise<WikiGraphData> {
  return http.get<WikiGraphData>(`/wiki/${bookId}/graph`, { params })
}

export function bootstrapWiki(bookId: number): Promise<WikiBootstrapResult> {
  return http.post<WikiBootstrapResult>(`/wiki/${bookId}/bootstrap`, {})
}
