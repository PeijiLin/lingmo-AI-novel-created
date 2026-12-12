/** 书架相关的纯计算：在读计数、继续阅读合并（云端 + 本地账本取新）。 */
import type { ReadingProgressMap } from './readingProgress'

export interface BookshelfBookLike {
  id?: number | null
}

export function countReadingBooks(
  books: BookshelfBookLike[],
  progress: Record<number, number>,
): number {
  return books.reduce((count, book) => {
    return book.id != null && progress[book.id] ? count + 1 : count
  }, 0)
}

/** 云端继续阅读条目的最小结构（见 api/progress ContinueReadingVo） */
export interface CloudProgressLike {
  bookId?: number | null
  chapterId?: number | null
  finishedAt?: number | null
  updatedAt?: number | null
  bookName?: string | null
  picUrl?: string | null
  authorName?: string | null
  chapterName?: string | null
  chapterNum?: number | null
}

export interface ContinueReadingItem {
  bookId: number
  chapterId: number
  /** epoch 毫秒 */
  updatedAt: number
  finished: boolean
  source: 'cloud' | 'local'
  bookName?: string | null
  picUrl?: string | null
  authorName?: string | null
  /** 仅云端胜出时可信（对应云端 chapterId） */
  chapterName?: string | null
  chapterNum?: number | null
}

/**
 * 合并云端进度与本地账本：每本书取 updatedAt 更新者（平局取云端），
 * 已读状态只进不退（云端 finishedAt 或本地盖章任一为真即已读）。
 */
export function mergeContinueReading(
  cloud: readonly CloudProgressLike[],
  local: ReadingProgressMap,
  finishedMap: Record<number, number>,
): ContinueReadingItem[] {
  const byBook = new Map<number, ContinueReadingItem>()

  for (const [key, entry] of Object.entries(local)) {
    const bookId = Number(key.split(':')[0])
    if (!Number.isInteger(bookId) || bookId <= 0) continue
    const existing = byBook.get(bookId)
    if (existing && existing.source === 'cloud') continue
    if (existing && existing.updatedAt >= entry.updatedAt) continue
    byBook.set(bookId, {
      bookId,
      chapterId: entry.chapterId,
      updatedAt: entry.updatedAt,
      finished: finishedMap[bookId] != null,
      source: 'local',
    })
  }

  for (const item of cloud) {
    const bookId = item.bookId
    if (bookId == null || !Number.isInteger(bookId) || bookId <= 0 || item.chapterId == null) continue
    const cloudUpdatedAt = item.updatedAt ?? 0
    const finished = item.finishedAt != null || finishedMap[bookId] != null
    const existing = byBook.get(bookId)
    // 本地较新则保留本地章节，但仍继承已读状态（只进不退）
    if (existing && existing.source === 'local' && existing.updatedAt > cloudUpdatedAt) {
      existing.finished = existing.finished || finished
      existing.bookName = item.bookName ?? existing.bookName
      existing.picUrl = item.picUrl ?? existing.picUrl
      existing.authorName = item.authorName ?? existing.authorName
      continue
    }
    byBook.set(bookId, {
      bookId,
      chapterId: item.chapterId,
      updatedAt: cloudUpdatedAt,
      finished,
      source: 'cloud',
      bookName: item.bookName,
      picUrl: item.picUrl,
      authorName: item.authorName,
      chapterName: item.chapterName,
      chapterNum: item.chapterNum,
    })
  }

  return [...byBook.values()].sort((a, b) => b.updatedAt - a.updatedAt)
}

export function countUnfinishedReading(items: readonly ContinueReadingItem[]): number {
  return items.reduce((count, item) => (item.finished ? count : count + 1), 0)
}
