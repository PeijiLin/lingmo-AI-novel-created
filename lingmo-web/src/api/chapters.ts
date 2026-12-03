/**
 * 创作章节稿（/creation/*，create_book 表）
 */
import { http } from '@/utils/http'
import type { ChapterDraft, ChapterDraftPageRequest, Page } from './types'

/** 新建章节的可编辑字段（章号与书籍由上层补齐） */
export interface ChapterDraftInput {
  title: string
  synopsis?: string
  content?: unknown
  wordCount?: number
  authorId?: number
}

/** 新增章节稿 */
export function addChapter(payload: ChapterDraftInput & { bookId: number; number: number }): Promise<ChapterDraft> {
  return http.post<ChapterDraft>('/creation/add', payload)
}

/** 更新章节稿全文（content 为 Tiptap JSON 文档，会触发定稿结算） */
export function updateChapter(payload: ChapterDraft & { expectedContentRevision?: number }): Promise<number | void> {
  return http.put<number | void>('/creation/update', payload)
}

/** 仅更新章节信息（标题 + 简介），不携带正文，不触发定稿结算 */
export function updateChapterMeta(payload: { id: number; title: string; synopsis: string; expectedContentRevision?: number }): Promise<number | void> {
  return http.put<number | void>('/creation/update', payload)
}

/** 按 bookId 分页查询章节稿 */
export function pageChapterDrafts(req: ChapterDraftPageRequest): Promise<Page<ChapterDraft>> {
  return http.post<Page<ChapterDraft>>('/creation/page/id', req)
}
