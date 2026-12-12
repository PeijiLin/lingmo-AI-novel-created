import { describe, expect, it } from 'vitest'
import { countReadingBooks, countUnfinishedReading, mergeContinueReading } from '../bookshelf'
import type { ReadingProgressMap } from '../readingProgress'

describe('countReadingBooks 书架在读计数', () => {
  it('书架为空时本地残留进度不算在读', () => {
    expect(countReadingBooks([], { 3: 120 })).toBe(0)
  })

  it('只统计书架里真实存在且有进度的书', () => {
    const books = [{ id: 3 }, { id: 4 }, { id: 5 }]
    const progress = { 3: 120, 5: 0, 99: 400 }
    expect(countReadingBooks(books, progress)).toBe(1)
  })

  it('本地没有进度时计数为 0', () => {
    expect(countReadingBooks([{ id: 3 }], {})).toBe(0)
  })
})

describe('mergeContinueReading 继续阅读合并', () => {
  const local = (entries: Record<string, { chapterId: number; scrollY: number; updatedAt: number }>): ReadingProgressMap => entries

  it('云端较新时取云端章节，本地较新时取本地章节', () => {
    const cloud = [
      { bookId: 6, chapterId: 31, updatedAt: 2000, finishedAt: null },
      { bookId: 7, chapterId: 41, updatedAt: 500, finishedAt: null },
    ]
    const merged = mergeContinueReading(cloud, local({
      '6:30': { chapterId: 30, scrollY: 10, updatedAt: 1000 },
      '7:42': { chapterId: 42, scrollY: 20, updatedAt: 900 },
    }), {})
    expect(merged.map((i) => [i.bookId, i.chapterId, i.source])).toEqual([
      [6, 31, 'cloud'],
      [7, 42, 'local'],
    ])
  })

  it('本地独有与云端独有的书都保留并按更新时间倒序', () => {
    const merged = mergeContinueReading(
      [{ bookId: 8, chapterId: 81, updatedAt: 3000, finishedAt: null }],
      local({ '9:91': { chapterId: 91, scrollY: 0, updatedAt: 4000 } }),
      {},
    )
    expect(merged.map((i) => i.bookId)).toEqual([9, 8])
    expect(merged[0].source).toBe('local')
    expect(merged[1].source).toBe('cloud')
  })

  it('已读状态只进不退：云端盖章或本地盖章都算已读，在读计数排除已读', () => {
    const merged = mergeContinueReading(
      [
        { bookId: 6, chapterId: 31, updatedAt: 1000, finishedAt: 900 },
        { bookId: 7, chapterId: 41, updatedAt: 2000, finishedAt: null },
        { bookId: 8, chapterId: 51, updatedAt: 3000, finishedAt: null },
      ],
      local({ '7:41': { chapterId: 41, scrollY: 0, updatedAt: 2500 } }),
      { 8: 2600 },
    )
    const byBook = new Map(merged.map((i) => [i.bookId, i.finished]))
    expect(byBook.get(6)).toBe(true)
    expect(byBook.get(7)).toBe(false)
    expect(byBook.get(8)).toBe(true)
    expect(countUnfinishedReading(merged)).toBe(1)
  })
})
