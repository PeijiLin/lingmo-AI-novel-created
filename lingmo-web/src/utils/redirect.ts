/**
 * 登录重定向白名单校验（DEF-16）：只接受本站单斜杠开头的站内路径。
 * 拒绝 //evil.com、/\evil.com、含协议/反斜杠/控制字符的值，以及 /login 自身（避免循环）。
 */
export function safeRedirect(raw: unknown, fallback = '/workbench'): string {
  if (typeof raw !== 'string' || !raw) return fallback
  const value = raw.trim()
  if (!value.startsWith('/') || value.startsWith('//') || value.startsWith('/\\')) return fallback
  if (/[\\]/.test(value)) return fallback
  if (/[\u0000-\u001f\u007f]/.test(value)) return fallback
  if (/^[a-z][a-z0-9+.-]*:/i.test(value.slice(1))) return fallback
  if (value === '/login' || value.startsWith('/login?')) return fallback
  try {
    const parsed = new URL(value, 'http://localhost')
    if (parsed.origin !== 'http://localhost') return fallback
    return `${parsed.pathname}${parsed.search}${parsed.hash}`
  } catch {
    return fallback
  }
}
