import { describe, expect, it } from 'vitest'
import { formatCompactCount } from '../format'

describe('formatCompactCount · 目录紧凑字数', () => {
  it('千位用 k、万位用 w，并去掉多余的 .0', () => {
    expect(formatCompactCount(999)).toBe('999')
    expect(formatCompactCount(1000)).toBe('1k')
    expect(formatCompactCount(2100)).toBe('2.1k')
    expect(formatCompactCount(10000)).toBe('1w')
    expect(formatCompactCount(12500)).toBe('1.3w')
  })

  it('空值与零不渲染单位，百万级不溢出', () => {
    expect(formatCompactCount(0)).toBe('')
    expect(formatCompactCount(null)).toBe('')
    expect(formatCompactCount(undefined)).toBe('')
    expect(formatCompactCount(Number.NaN)).toBe('')
    expect(formatCompactCount(1_200_000)).toBe('120w')
  })
})
