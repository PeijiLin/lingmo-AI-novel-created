/**
 * 整书规划草稿 · 章卡分卷分组（无 Vue / 无接口依赖）。
 *
 * 章卡下标 i 的绝对章序 = startOrdinal + i（续写规划从 continuation.startOrdinal 起）。
 * - 有卷概要：每卷取落在 [startOrdinal, endOrdinal] 内的章卡，空卷与缺区间的卷跳过；
 * - 未覆盖到的章卡（如追加章节）收进末尾「未归属卷」组；无卷时全部落入单一「未分卷」组。
 */
import type { BookVolumeSummary } from '@/api/wholeBook'

export interface DraftChapterGroup {
  key: string
  volume: BookVolumeSummary | null
  volumeNo: number | null
  /** 该组首尾章序（绝对章序） */
  startOrdinal: number
  endOrdinal: number
  /** 该组章卡在 draftForm.chapters 中的下标（升序） */
  indices: number[]
}

export function groupDraftChapters(
  volumes: BookVolumeSummary[] | null | undefined,
  chapterCount: number,
  startOrdinal: number,
): DraftChapterGroup[] {
  const list = volumes ?? []
  const groups: DraftChapterGroup[] = []
  const used = new Set<number>()

  if (list.length > 0) {
    const ordered = [...list].sort((a, b) => (a.startOrdinal ?? 0) - (b.startOrdinal ?? 0))
    for (let index = 0; index < ordered.length; index += 1) {
      const volume = ordered[index]
      const volumeNo = volume.volumeNo ?? list.indexOf(volume) + 1
      const start = volume.startOrdinal
      const end = volume.endOrdinal
      if (start == null || end == null) continue
      const indices: number[] = []
      for (let cardIndex = 0; cardIndex < chapterCount; cardIndex += 1) {
        const ordinal = startOrdinal + cardIndex
        if (ordinal >= start && ordinal <= end && !used.has(cardIndex)) {
          indices.push(cardIndex)
          used.add(cardIndex)
        }
      }
      if (!indices.length) continue
      groups.push({
        key: `vol-${volume.volumeKey ?? volumeNo}`,
        volume,
        volumeNo,
        startOrdinal: startOrdinal + indices[0],
        endOrdinal: startOrdinal + indices[indices.length - 1],
        indices,
      })
    }
  }

  const rest: number[] = []
  for (let index = 0; index < chapterCount; index += 1) {
    if (!used.has(index)) rest.push(index)
  }
  if (rest.length) {
    groups.push({
      key: list.length > 0 ? 'unassigned' : 'flat',
      volume: null,
      volumeNo: null,
      startOrdinal: startOrdinal + rest[0],
      endOrdinal: startOrdinal + rest[rest.length - 1],
      indices: rest,
    })
  }
  return groups
}
