import { describe, expect, it } from 'vitest'
import { formatClockTime, formatDateTime } from '../datetime'

describe('datetime · 本地化时间显示', () => {
  it('把 ISO 时间转成本地日期时间，不再是原始 UTC 串', () => {
    const iso = '2026-12-18T07:55:49.288+00:00'
    const out = formatDateTime(iso)
    expect(out).toBe(new Date(iso).toLocaleString('zh-CN', { hour12: false }))
    expect(out).not.toContain('T')
    expect(out).not.toContain('+00:00')
  })

  it('formatClockTime 只显示时:分:秒', () => {
    const iso = '2026-12-18T07:55:49.288+00:00'
    expect(formatClockTime(iso)).toBe(new Date(iso).toLocaleTimeString('zh-CN', { hour12: false }))
  })

  it('空值返回空串，非法时间原样返回', () => {
    expect(formatDateTime(null)).toBe('')
    expect(formatDateTime(undefined)).toBe('')
    expect(formatClockTime('')).toBe('')
    expect(formatDateTime('not-a-date')).toBe('not-a-date')
  })
})
