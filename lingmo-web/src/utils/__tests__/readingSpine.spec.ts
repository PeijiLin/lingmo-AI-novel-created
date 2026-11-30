import { describe, expect, it } from 'vitest'
import { spinePosition, spineTicks } from '../readingSpine'

describe('readingSpine · 书脊刻度采样', () => {
  it('章节数不超过上限时返回全部刻度', () => {
    expect(spineTicks(10, 3, 80)).toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9])
  })

  it('没有章节时没有刻度', () => {
    expect(spineTicks(0, 0, 80)).toEqual([])
  })

  it('只有一章时仍有该章刻度', () => {
    expect(spineTicks(1, 0, 80)).toEqual([0])
  })

  it('超过上限时采样且当前章一定在列、不重复、有序', () => {
    const ticks = spineTicks(100, 50, 20)

    expect(ticks).toHaveLength(21)
    expect(ticks).toContain(50)
    expect(new Set(ticks).size).toBe(ticks.length)
    expect([...ticks].sort((a, b) => a - b)).toEqual(ticks)
    expect(ticks.every((i) => i >= 0 && i < 100)).toBe(true)
  })

  it('当前章已在采样结果中时不额外插入', () => {
    const ticks = spineTicks(100, 47, 20)

    expect(ticks).toHaveLength(20)
    expect(ticks).toContain(47)
  })
})

describe('readingSpine · 墨滴位置', () => {
  it('单章时按章内滚动进度定位', () => {
    expect(spinePosition(0, 1, 0.5)).toBe(0.5)
  })

  it('多章时等于章索引加章内进度占总章数的比例', () => {
    expect(spinePosition(2, 10, 0.5)).toBe(0.25)
    expect(spinePosition(9, 10, 1)).toBe(1)
    expect(spinePosition(0, 10, 0)).toBe(0)
  })

  it('章内进度越界时收敛到 0..1', () => {
    expect(spinePosition(2, 10, 2)).toBe(0.3)
    expect(spinePosition(2, 10, -1)).toBe(0.2)
  })

  it('没有章节时位置为 0', () => {
    expect(spinePosition(0, 0, 0.5)).toBe(0)
  })
})
