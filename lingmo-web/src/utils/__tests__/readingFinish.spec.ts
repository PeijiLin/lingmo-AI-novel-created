import { describe, expect, it } from 'vitest'
import { isFinished, markFinished, parseFinished } from '../readingFinish'

describe('readingFinish', () => {
  it('解析时剔除非法键与时间', () => {
    const map = parseFinished(JSON.stringify({ 1: 100, 2: 'x', abc: 3, 4: 0 }))
    expect(map).toEqual({ 1: 100 })
    expect(isFinished(map, 1)).toBe(true)
    expect(isFinished(map, 2)).toBe(false)
  })

  it('盖章幂等且不覆盖原时间', () => {
    const first = markFinished({}, 7, 100)
    expect(first[7]).toBe(100)
    expect(markFinished(first, 7, 999)).toEqual(first)
    expect(markFinished(first, 8, 999)[8]).toBe(999)
  })
})
