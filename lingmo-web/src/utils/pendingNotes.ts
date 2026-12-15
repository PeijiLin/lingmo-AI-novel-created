/**
 * 待采纳朱批持久化（DEF-07，2026-12-15 测试修复）。
 *
 * 刷新/离开创作台后，AI 已生成、待采纳的朱批不再凭空丢失：按「书:章」维度落
 * localStorage（token 已消耗的产出属用户资产，恢复优先于整洁）。范围与上限：
 * 每章至多 10 条、单条正文至多 100k 字、30 天过期自动淘汰；结构与字段严格校验，
 * 脏数据静默丢弃。跨设备漫游属后端落库范畴，留作后续增强（见清单备注）。
 */
import type { AiAction } from '@/composables/useAiCreation'
import { scopedGetItem, scopedRemoveItem, scopedSetItem } from '@/utils/localScope'

export interface PendingNoteRecord {
  /** 稳定键：恢复时按它去重 */
  key: string
  kind: AiAction
  label: string
  text: string
  anchorPos: number
  draft?: boolean
  savedAt: number
}

const MAX_PER_CHAPTER = 10
const MAX_TEXT_CHARS = 100_000
export const PENDING_NOTE_MAX_AGE_MS = 30 * 24 * 60 * 60 * 1000

const KINDS: ReadonlySet<string> = new Set(['续写', '润色', '审校'])

function storageKey(bookId: number, chapterId: number): string {
  return `novel_pending_notes:${bookId}:${chapterId}`
}

function isValidRecord(value: unknown, now: number): value is PendingNoteRecord {
  if (!value || typeof value !== 'object') return false
  const r = value as Record<string, unknown>
  return typeof r.key === 'string' && r.key.length > 0 && r.key.length <= 128
    && typeof r.kind === 'string' && KINDS.has(r.kind)
    && typeof r.label === 'string' && r.label.length <= 200
    && typeof r.text === 'string' && r.text.length > 0 && r.text.length <= MAX_TEXT_CHARS
    && typeof r.anchorPos === 'number' && Number.isFinite(r.anchorPos) && r.anchorPos >= 0
    && (r.draft === undefined || typeof r.draft === 'boolean')
    && typeof r.savedAt === 'number' && Number.isFinite(r.savedAt)
    && now - r.savedAt <= PENDING_NOTE_MAX_AGE_MS
    && now >= r.savedAt
}

export function savePendingNotes(bookId: number, chapterId: number, records: PendingNoteRecord[]): void {
  try {
    const key = storageKey(bookId, chapterId)
    if (!records.length) {
      scopedRemoveItem(key)
      return
    }
    const payload = records
      .slice(0, MAX_PER_CHAPTER)
      .map((r) => ({ ...r, savedAt: Date.now() }))
    scopedSetItem(key, JSON.stringify(payload))
  } catch {
    // 配额满/隐私模式等：持久化失败绝不影响创作主流程
  }
}

export function loadPendingNotes(bookId: number, chapterId: number): PendingNoteRecord[] {
  try {
    const raw = scopedGetItem(storageKey(bookId, chapterId))
    if (!raw) return []
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    const now = Date.now()
    return parsed
      .filter((r): r is PendingNoteRecord => isValidRecord(r, now))
      .slice(0, MAX_PER_CHAPTER)
  } catch {
    return []
  }
}

export function clearPendingNotes(bookId: number, chapterId: number): void {
  scopedRemoveItem(storageKey(bookId, chapterId))
}
