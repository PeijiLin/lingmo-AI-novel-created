/**
 * 整书字数联动（T18）：章数 × 每章字数 ≈ 总字数三者互相校验。
 * 章数/每章字数任一非正整数时无预估；总字数非法时不报不一致（仅缺参考值）。
 */
export interface WholeBookWordEstimate {
  chapters: number
  perChapter: number
  estimate: number
  /** 按预估对齐后的总字数（字符串，回填输入框用） */
  alignedTotal: string
  mismatch: boolean
}

function parsePositiveInt(raw: string): number | null {
  const trimmed = raw.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const value = Number(trimmed)
  return Number.isInteger(value) && value > 0 ? value : null
}

export function estimateWholeBookWords(
  chaptersRaw: string,
  perChapterRaw: string,
  totalRaw: string,
): WholeBookWordEstimate | null {
  const chapters = parsePositiveInt(chaptersRaw)
  const perChapter = parsePositiveInt(perChapterRaw)
  if (chapters == null || perChapter == null) return null
  const estimate = chapters * perChapter
  const total = parsePositiveInt(totalRaw)
  return {
    chapters,
    perChapter,
    estimate,
    alignedTotal: String(estimate),
    mismatch: total != null && total !== estimate,
  }
}
