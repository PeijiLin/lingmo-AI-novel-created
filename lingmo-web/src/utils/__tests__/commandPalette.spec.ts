import { describe, expect, it } from 'vitest'
import { fuzzyScore } from '../commandPalette'

describe('commandPalette · fuzzyScore', () => {
  it('精确前缀最高分', () => {
    expect(fuzzyScore('文房', '文房')).toBeGreaterThan(fuzzyScore('文', '文房'))
  })
  it('大小写不敏感', () => {
    expect(fuzzyScore('k', 'Knowledge')).toBe(fuzzyScore('K', 'knowledge'))
  })
  it('不匹配返回 -1', () => {
    expect(fuzzyScore('xyz', '文房')).toBe(-1)
  })
  it('子序列匹配得分 > -1 但低于连续', () => {
    const seq = fuzzyScore('wf', 'wenfang')
    const cont = fuzzyScore('wen', 'wenfang')
    expect(seq).toBeGreaterThan(-1)
    expect(seq).toBeLessThan(cont)
  })
})
