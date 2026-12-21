/** 目录紧凑字数：1000 → 1k，12500 → 1.3w；0/空值返回空串。 */
export function formatCompactCount(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value) || value <= 0) return ''
  const trim = (n: number) => n.toFixed(1).replace(/\.0$/, '')
  if (value >= 10000) return `${trim(value / 10000)}w`
  if (value >= 1000) return `${trim(value / 1000)}k`
  return String(Math.round(value))
}
