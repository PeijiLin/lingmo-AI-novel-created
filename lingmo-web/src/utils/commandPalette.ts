export interface PaletteCommand {
  id: string
  label: string
  hint?: string
  run: () => void
}

/**
 * 模糊匹配评分：-1 不匹配；连续子串高分；非连续子序列低分。大小写不敏感。
 */
export function fuzzyScore(query: string, label: string): number {
  const q = query.trim().toLowerCase()
  if (!q) return 0
  const target = label.toLowerCase()
  if (target.includes(q)) return 1000 + (target.length - q.length) * -1
  // 子序列匹配
  let ti = 0
  let score = 0
  let lastMatch = -2
  for (const ch of q) {
    const idx = target.indexOf(ch, ti)
    if (idx === -1) return -1
    if (idx === lastMatch + 1) score += 10
    else score += 1
    lastMatch = idx
    ti = idx + 1
  }
  return score
}
