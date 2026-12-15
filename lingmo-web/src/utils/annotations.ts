import { scopedGetItem, scopedSetItem } from '@/utils/localScope'

export interface Annotation {
  id: string
  bookId: number
  chapterId: number
  quote: string
  note: string
  createdAt: number
}

const STORAGE_KEY = 'novel_annotations'

function readAll(): Annotation[] {
  try {
    const raw = scopedGetItem(STORAGE_KEY)
    const parsed: unknown = JSON.parse(raw ?? '[]')
    if (!Array.isArray(parsed)) return []
    return parsed.filter((a): a is Annotation =>
      !!a && typeof a === 'object' &&
      typeof (a as Annotation).id === 'string' &&
      typeof (a as Annotation).bookId === 'number' &&
      typeof (a as Annotation).chapterId === 'number' &&
      typeof (a as Annotation).quote === 'string' &&
      typeof (a as Annotation).note === 'string',
    )
  } catch {
    return []
  }
}

function writeAll(list: Annotation[]): void {
  scopedSetItem(STORAGE_KEY, JSON.stringify(list))
}

export function listAnnotations(bookId: number, chapterId?: number): Annotation[] {
  return readAll().filter((a) => a.bookId === bookId && (chapterId == null || a.chapterId === chapterId))
}

export function addAnnotation(input: Omit<Annotation, 'id' | 'createdAt'>): Annotation {
  const item: Annotation = {
    ...input,
    id: (typeof crypto !== 'undefined' && 'randomUUID' in crypto) ? crypto.randomUUID() : `${Date.now()}-${Math.random()}`,
    createdAt: Date.now(),
  }
  const list = readAll()
  list.push(item)
  writeAll(list)
  return item
}

export function removeAnnotation(id: string): void {
  writeAll(readAll().filter((a) => a.id !== id))
}

/** 并入云端批注（C4）：仅加入本地尚缺的 id，返回实际新增数（重复合并幂等） */
export function mergeCloudAnnotations(incoming: Annotation[]): number {
  const list = readAll()
  const existing = new Set(list.map((a) => a.id))
  let added = 0
  for (const ann of incoming) {
    if (!ann || typeof ann.id !== 'string' || existing.has(ann.id)) continue
    list.push(ann)
    existing.add(ann.id)
    added++
  }
  if (added > 0) writeAll(list)
  return added
}

export function renderAnnotatedText(text: string, annotations: Annotation[]): Array<{ text: string; annotationId?: string }> {
  const out: Array<{ text: string; annotationId?: string }> = []
  let cursor = 0
  const used = new Set<string>()
  // 按 createdAt 升序处理，重复 quote 只标注首次出现
  const ordered = [...annotations].sort((a, b) => a.createdAt - b.createdAt)
  for (const ann of ordered) {
    if (used.has(ann.quote)) continue
    const idx = text.indexOf(ann.quote, cursor)
    if (idx === -1) continue
    if (idx > cursor) out.push({ text: text.slice(cursor, idx) })
    out.push({ text: ann.quote, annotationId: ann.id })
    used.add(ann.quote)
    cursor = idx + ann.quote.length
  }
  if (cursor < text.length) out.push({ text: text.slice(cursor) })
  if (out.length === 0 && text.length > 0) out.push({ text })
  return out
}
