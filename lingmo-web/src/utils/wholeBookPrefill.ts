/**
 * 整书意图预填（§6.4 新建作品减步）：
 * 工作台「新建作品 → AI 整书」提交时把已填的书名/简介/章数/每章字数/视角/文风暂存，
 * 规划发起失败或用户重进整书工作室时，IntentForm 以带入值预填。
 */
import { scopedGetItem, scopedRemoveItem, scopedSetItem } from '@/utils/localScope'

export interface WholeBookIntentPrefill {
  synopsis: string
  chapterCount: string
  targetTotalWords: string
  targetChapterWords: string
  pov: string
  style: string
}

export function wholeBookPrefillKey(bookId: number): string {
  return `lingmo:whole-intent:${bookId}`
}

export function writeWholeBookPrefill(bookId: number, prefill: WholeBookIntentPrefill): void {
  if (typeof localStorage === 'undefined') return
  scopedSetItem(wholeBookPrefillKey(bookId), JSON.stringify(prefill))
}

export function readWholeBookPrefill(bookId: number): WholeBookIntentPrefill | null {
  if (typeof localStorage === 'undefined') return null
  const raw = scopedGetItem(wholeBookPrefillKey(bookId))
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw) as Partial<WholeBookIntentPrefill>
    return {
      synopsis: typeof parsed.synopsis === 'string' ? parsed.synopsis : '',
      chapterCount: typeof parsed.chapterCount === 'string' ? parsed.chapterCount : '',
      targetTotalWords: typeof parsed.targetTotalWords === 'string' ? parsed.targetTotalWords : '',
      targetChapterWords: typeof parsed.targetChapterWords === 'string' ? parsed.targetChapterWords : '',
      pov: typeof parsed.pov === 'string' ? parsed.pov : '',
      style: typeof parsed.style === 'string' ? parsed.style : '',
    }
  } catch {
    return null
  }
}

export function clearWholeBookPrefill(bookId: number): void {
  if (typeof localStorage === 'undefined') return
  scopedRemoveItem(wholeBookPrefillKey(bookId))
}
