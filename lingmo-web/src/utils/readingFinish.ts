/** 读完盖章：仅存本地的「已读完」书目，键为 bookId，值为盖章时间戳。 */

export const FINISHED_BOOKS_KEY = 'novel_finished_books'

export type FinishedMap = Record<number, number>

export function parseFinished(raw: string | null | undefined): FinishedMap {
  try {
    const parsed: unknown = JSON.parse(raw ?? '')
    if (!parsed || typeof parsed !== 'object') return {}
    const result: FinishedMap = {}
    for (const [key, value] of Object.entries(parsed as Record<string, unknown>)) {
      const bookId = Number(key)
      if (!Number.isInteger(bookId) || bookId <= 0) continue
      if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) continue
      result[bookId] = value
    }
    return result
  } catch {
    return {}
  }
}

export function isFinished(map: FinishedMap, bookId: number): boolean {
  return Number.isFinite(bookId) && map[bookId] != null
}

/** 幂等盖章：已盖过就保留原时间 */
export function markFinished(map: FinishedMap, bookId: number, now = Date.now()): FinishedMap {
  if (!Number.isInteger(bookId) || bookId <= 0) return { ...map }
  if (isFinished(map, bookId)) return { ...map }
  return { ...map, [bookId]: now }
}
