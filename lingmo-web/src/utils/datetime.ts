/**
 * 本地化时间显示：界面统一走这里，不直接暴露后端原始 UTC ISO 串。
 */
export function formatDateTime(at?: string | null): string {
  if (!at) return ''
  const date = new Date(at)
  if (Number.isNaN(date.getTime())) return at
  return date.toLocaleString('zh-CN', { hour12: false })
}

export function formatClockTime(at?: string | null): string {
  if (!at) return ''
  const date = new Date(at)
  if (Number.isNaN(date.getTime())) return at
  return date.toLocaleTimeString('zh-CN', { hour12: false })
}
